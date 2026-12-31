package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.TimeUnit;

/** Runs {@link LeakProbe} in a separate JVM and reports what got out of it. */
public final class LeakCheck implements AutoCloseable {
	/** @param arrived what reached a canary, as {@code <way> <address>}; @param output what the probe printed */
	public record Result(Set<String> arrived, String output, List<String> guardLog) {
		boolean finished() { return output.contains("DONE"); }
	}

	private final Path folder;
	private final Set<String> arrived = new ConcurrentSkipListSet<>();
	private final List<AutoCloseable> open = new ArrayList<>();
	private final List<String> canaries = new ArrayList<>();
	private final Set<String> expected = new TreeSet<>();
	private final Path socketFile;
	private final int stand;

	public LeakCheck(Path folder) throws IOException {
		this.folder = folder;
		for (InetAddress address : addresses()) {
			String host = address.getHostAddress();
			canaries.addAll(List.of(host, "" + tcp(address, host), "" + udp(address, host)));
			LeakProbe.TCP.forEach(way -> expected.add(way + " " + host));
			LeakProbe.UDP.forEach(way -> expected.add(way + " " + host));
		}
		stand = tcp(InetAddress.getByName("127.0.0.1"), "stand-in");
		// Not in the work folder: a socket's path may only be about 100 characters long.
		socketFile = Files.createTempDirectory("rehearsal").resolve("s");
		var server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(socketFile));
		open.add(server);
		expected.add("unix file");
		listen(() -> {
			try (var channel = server.accept()) {
				var buffer = ByteBuffer.allocate(64);
				channel.read(buffer);
				arrived.add("unix file");
			}
		});
	}

	/** Every way out that must work without the guard, or the check itself proves nothing. */
	public Set<String> expected() { return expected; }

	/** Throws unless the guard, under the server's own Java and options, lets nothing out. */
	void verify(Config config, Path guardJar) throws IOException, InterruptedException {
		// The heap options would make the probe claim the whole server's memory.
		var options = config.jvmArgs().stream().filter(arg -> !arg.startsWith("-Xm") && !arg.startsWith("-XX:")).toList();
		Result result = run(config.javaHome(), guardJar, options);
		if (!result.finished() || !result.arrived().equals(Set.of("redirected stand-in")) || result.output().contains("RAN process") || !result.output().contains("LISTENS only here"))
			throw new Stop("The isolation test failed, so the server was not started. Connections that got out: " + result.arrived() + "\n" + result.output());
	}

	/** @param guardJar the agent, or null to run unprotected */
	public Result run(Path javaHome, Path guardJar, List<String> options) throws IOException, InterruptedException {
		arrived.clear();
		Path output = Files.createTempFile(folder, "probe", ".txt");
		Path log = Files.createTempFile(folder, "guard", ".log");
		int real = freePort(); // stands for the real database: nothing listens there
		var command = new ArrayList<>(List.of(javaHome.resolve("bin").resolve("java").toString()));
		command.addAll(options);
		if (guardJar != null) command.add("-javaagent:" + guardJar + "=" + log + "|localhost:" + real + "=" + stand);
		command.addAll(List.of("-cp", System.getProperty("java.class.path"), LeakProbe.class.getName(), socketFile.toString(), "" + real));
		command.addAll(canaries);
		Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
		if (!process.waitFor(90, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
		Thread.sleep(300); // let the last packets land
		return new Result(new TreeSet<>(arrived), Files.readString(output), Files.readAllLines(log));
	}

	private static List<InetAddress> addresses() throws IOException {
		var addresses = new ArrayList<>(List.of(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("::1")));
		for (NetworkInterface network : NetworkInterface.networkInterfaces().toList()) {
			if (!network.isUp() || network.isLoopback()) continue;
			network.inetAddresses().filter(Inet4Address.class::isInstance).findFirst().ifPresent(addresses::add);
		}
		return addresses;
	}

	private int tcp(InetAddress address, String label) throws IOException {
		var server = new ServerSocket(0, 50, address);
		open.add(server);
		listen(() -> {
			try (Socket socket = server.accept()) {
				socket.setSoTimeout(3000);
				byte[] data = new byte[256];
				int length = Math.max(0, socket.getInputStream().read(data));
				String text = new String(data, 0, length, StandardCharsets.UTF_8);
				if (text.startsWith("GET /")) {
					text = text.substring(5, text.indexOf(' ', 5));
					socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.UTF_8));
				}
				arrived.add((text.isEmpty() ? "connection" : text) + " " + label);
			}
		});
		return server.getLocalPort();
	}

	private int udp(InetAddress address, String label) throws IOException {
		var socket = new DatagramSocket(new InetSocketAddress(address, 0));
		open.add(socket);
		listen(() -> {
			var packet = new DatagramPacket(new byte[256], 256);
			socket.receive(packet);
			arrived.add(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8) + " " + label);
		});
		return socket.getLocalPort();
	}

	private interface Step { void run() throws IOException; }

	private void listen(Step step) {
		Thread.ofPlatform().daemon().start(() -> {
			while (true) {
				try {
					step.run();
				} catch (java.net.SocketTimeoutException e) {
					arrived.add("silent connection");
				} catch (java.nio.channels.ClosedChannelException e) {
					return;
				} catch (IOException e) {
					if (closed) return;
				}
			}
		});
	}

	private volatile boolean closed;

	static int freePort() throws IOException {
		try (var socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	@Override
	public void close() throws Exception {
		closed = true;
		for (AutoCloseable resource : open) resource.close();
		Files.deleteIfExists(socketFile);
		Files.deleteIfExists(socketFile.getParent());
	}
}
