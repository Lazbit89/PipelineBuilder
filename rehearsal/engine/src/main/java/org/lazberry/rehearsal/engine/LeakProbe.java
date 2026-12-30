package org.lazberry.rehearsal.engine;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.Socket;
import java.net.StandardProtocolFamily;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousSocketChannel;
import java.nio.channels.DatagramChannel;
import java.nio.channels.Selector;
import java.nio.channels.SelectionKey;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Tries every way out of a JVM. {@link LeakCheck} runs it and watches what arrives. */
public final class LeakProbe {
	static final List<String> TCP = List.of("socket", "channel", "nonblocking", "async", "http-client", "url");
	static final List<String> UDP = List.of("datagram", "datagram-connected", "multicast", "udp-channel", "udp-channel-connected");

	private interface Attempt { void run() throws Exception; }

	/** Args: socket file, port of a redirected address, then {@code host tcpPort udpPort} for every canary. */
	public static void main(String[] args) throws Exception {
		for (int i = 2; i < args.length; i += 3) {
			String host = args[i];
			var tcp = new InetSocketAddress(host, Integer.parseInt(args[i + 1]));
			var udp = new InetSocketAddress(host, Integer.parseInt(args[i + 2]));
			tcp(tcp);
			udp(udp);
		}
		attempt("unix", () -> {
			try (var channel = SocketChannel.open(StandardProtocolFamily.UNIX)) {
				channel.connect(UnixDomainSocketAddress.of(Path.of(args[0])));
				channel.write(bytes("unix"));
			}
		});
		attempt("process", () -> {
			new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-version")
					.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
			System.out.println("RAN process");
		});
		attempt("redirected", () -> {
			try (var socket = new Socket("127.0.0.1", Integer.parseInt(args[1]))) {
				socket.getOutputStream().write("redirected".getBytes(StandardCharsets.UTF_8));
			}
		});
		attempt("own-port", () -> {
			try (var server = ServerSocketChannel.open().bind(new InetSocketAddress("127.0.0.1", 0));
			     var client = SocketChannel.open(server.getLocalAddress());
			     var accepted = server.accept()) {
				System.out.println("RAN own-port");
			}
		});
		attempt("listen", () -> {
			// Channels ask the system for the address; ServerSocket only repeats what it was told.
			try (var server = ServerSocketChannel.open().bind(new InetSocketAddress(0)); var channel = DatagramChannel.open().bind(new InetSocketAddress(0))) {
				boolean here = ((InetSocketAddress) server.getLocalAddress()).getAddress().isLoopbackAddress() && ((InetSocketAddress) channel.getLocalAddress()).getAddress().isLoopbackAddress();
				System.out.println(here ? "LISTENS only here" : "LISTENS to everyone");
			}
		});
		System.out.println("DONE");
		System.exit(0);
	}

	private static void tcp(InetSocketAddress target) {
		String url = "http://" + (target.getAddress().getHostAddress().contains(":")
				? "[" + target.getAddress().getHostAddress() + "]" : target.getAddress().getHostAddress()) + ":" + target.getPort() + "/";
		attempt("socket", () -> {
			try (var socket = new Socket()) {
				socket.connect(target, 3000);
				socket.getOutputStream().write("socket".getBytes(StandardCharsets.UTF_8));
			}
		});
		attempt("channel", () -> {
			try (var channel = SocketChannel.open(target)) {
				channel.write(bytes("channel"));
			}
		});
		attempt("nonblocking", () -> {
			try (var selector = Selector.open(); var channel = SocketChannel.open()) {
				channel.configureBlocking(false);
				if (!channel.connect(target)) {
					channel.register(selector, SelectionKey.OP_CONNECT);
					selector.select(3000);
					channel.finishConnect();
				}
				channel.write(bytes("nonblocking"));
			}
		});
		attempt("async", () -> {
			try (var channel = AsynchronousSocketChannel.open()) {
				channel.connect(target).get(3, TimeUnit.SECONDS);
				channel.write(bytes("async")).get(3, TimeUnit.SECONDS);
			}
		});
		attempt("http-client", () -> HttpClient.newHttpClient().send(
				HttpRequest.newBuilder(URI.create(url + "http-client")).timeout(Duration.ofSeconds(3)).build(),
				HttpResponse.BodyHandlers.discarding()));
		attempt("url", () -> {
			var connection = (HttpURLConnection) URI.create(url + "url").toURL().openConnection();
			connection.setConnectTimeout(3000);
			connection.setReadTimeout(3000);
			connection.getResponseCode();
		});
	}

	private static void udp(InetSocketAddress target) {
		attempt("datagram", () -> {
			try (var socket = new DatagramSocket()) {
				socket.send(packet("datagram", target));
			}
		});
		attempt("datagram-connected", () -> {
			try (var socket = new DatagramSocket()) {
				socket.connect(target);
				socket.send(packet("datagram-connected", target));
			}
		});
		attempt("multicast", () -> {
			try (var socket = new MulticastSocket()) {
				socket.send(packet("multicast", target));
			}
		});
		attempt("udp-channel", () -> {
			try (var channel = DatagramChannel.open()) {
				channel.send(bytes("udp-channel"), target);
			}
		});
		attempt("udp-channel-connected", () -> {
			try (var channel = DatagramChannel.open()) {
				channel.connect(target);
				channel.write(bytes("udp-channel-connected"));
			}
		});
	}

	private static void attempt(String name, Attempt attempt) {
		try {
			attempt.run();
		} catch (Exception e) {
			System.out.println("FAILED " + name + " " + e);
		}
	}

	private static ByteBuffer bytes(String text) {
		return ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
	}

	private static DatagramPacket packet(String text, InetSocketAddress target) {
		byte[] data = text.getBytes(StandardCharsets.UTF_8);
		return new DatagramPacket(data, data.length, target);
	}

	private LeakProbe() {}
}
