package org.lazberry.rehearsal.helper;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Looks after the Minecraft servers on their own computer.
 * <pre>
 * serve FOLDER [--wait]  the helper; --wait takes over from a running one when that ends
 * connect FOLDER         joins its input and output to the helper, starting or replacing it first
 * receive FOLDER         takes files from its input: the length as 8 bytes, then the content; answers each with "file NAME"
 * send                   writes files to its output, one as it is, several or a folder as a ZIP; its input says which, as JSON
 * unzip                  unpacks the ZIP that its input names, as JSON; says how far it is, then "done NAME" or "error WHY"
 * </pre>
 * They talk over a socket file in FOLDER, which only the user can open. No port is opened.
 */
public final class Main {
	public static void main(String[] args) throws Exception {
		if (args[0].equals("send")) {
			ServerFiles.send(asked(ServerFiles.Pack.class));
			return;
		}
		if (args[0].equals("unzip")) {
			var asked = asked(ServerFiles.Zipped.class);
			try {
				ServerFiles.unzip(Path.of(asked.zip()), Path.of(asked.into()), System.out);
			} catch (IOException e) {
				System.out.println("error " + (e.getMessage() != null && e.getMessage().contains("No space left") ? "The disk of the computer is full." : e.getMessage()));
			}
			return;
		}
		Path folder = Path.of(args[1]).toAbsolutePath().normalize();
		if (args[0].equals("serve")) serve(folder, args.length > 2);
		else if (args[0].equals("connect")) connect(folder);
		else if (args[0].equals("receive")) ServerFiles.receive(folder, System.in, System.out);
		else throw new IllegalArgumentException(args[0]);
	}

	private static <T> T asked(Class<T> what) throws IOException {
		return new Gson().fromJson(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine(), what);
	}

	/** The folder this program lies in, named after its contents. */
	private static Path home() throws Exception {
		return Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath().getParent();
	}

	private static void serve(Path folder, boolean wait) throws Exception {
		var lock = FileChannel.open(folder.resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
		if ((wait ? lock.lock() : lock.tryLock()) == null) return;
		String version = home().getFileName().toString();
		var helper = new Helper(folder);
		Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay(helper::tick, 0, 1, TimeUnit.SECONDS);

		Path socket = folder.resolve("socket");
		Files.deleteIfExists(socket);
		var server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
		server.bind(UnixDomainSocketAddress.of(socket));
		while (true) {
			var client = server.accept();
			Thread.ofPlatform().daemon().start(() -> talk(client, helper, version));
		}
	}

	/** One request and one answer per line, both JSON. */
	private static void talk(SocketChannel client, Helper helper, String version) {
		var gson = new Gson();
		try (client; var in = new BufferedReader(Channels.newReader(client, StandardCharsets.UTF_8)); var out = Channels.newWriter(client, StandardCharsets.UTF_8)) {
			for (String line; (line = in.readLine()) != null; ) {
				var answer = new JsonObject();
				boolean exit = false;
				try {
					var request = JsonParser.parseString(line).getAsJsonObject();
					String op = request.get("op").getAsString();
					exit = op.equals("exit");
					answer.add("ok", gson.toJsonTree(op.equals("version") || exit ? version : helper.answer(request)));
				} catch (Exception e) {
					answer.addProperty("error", e.getMessage() == null ? e.toString() : e.getMessage());
				}
				out.write(gson.toJson(answer) + "\n");
				out.flush();
				if (exit) synchronized (helper) { System.exit(0); } // not in the middle of starting a server
			}
		} catch (IOException e) {
			// The other side is gone.
		}
	}

	private static void connect(Path folder) throws Exception {
		Path home = home();
		Files.createDirectories(folder);
		var channel = open(folder);
		// shortcut: two PCs with different versions of the app replace each other's helper; compare release numbers once there are releases.
		// More than once, because a service that was waiting for its turn may still be the old version.
		for (int i = 0; channel == null || !version(channel).equals(home.getFileName().toString()); i++) {
			if (i == 3) throw new IOException("Could not replace the helper on the computer with the new version.");
			prepare(folder, home);
			if (channel != null) {
				ask(channel, "exit");
				channel.close();
				Thread.sleep(300);
			}
			channel = Files.exists(Helper.SERVICE) ? await(folder, 10) : null;
			if (channel == null) channel = launch(folder);
		}
		System.out.println("ready");
		var socket = channel;
		Thread.ofPlatform().daemon().start(() -> {
			try {
				Channels.newInputStream(socket).transferTo(System.out);
			} catch (IOException e) {
				// Ends below.
			}
			System.exit(1);
		});
		System.in.transferTo(Channels.newOutputStream(socket));
		System.exit(0);
	}

	/** The service, and the next helper, run whatever "current" points to. */
	private static void prepare(Path folder, Path home) throws IOException {
		Path next = folder.resolve("current.new");
		Files.deleteIfExists(next);
		Files.createSymbolicLink(next, home);
		Files.move(next, folder.resolve("current"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		Helper.write(folder.resolve("mc-helper.service"), service(java(), folder, System.getProperty("user.name")));
	}

	private static SocketChannel launch(Path folder) throws Exception {
		Path log = folder.resolve("helper.log");
		// The old one may need a moment to let go of the lock.
		for (int i = 0; i < 3; i++) {
			new ProcessBuilder("setsid", java(), "-Xmx128m", "-XX:+UseSerialGC", "-cp", folder.resolve("current") + "/*", Main.class.getName(), "serve", folder.toString())
					.redirectInput(new File("/dev/null")).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
			var channel = await(folder, 5);
			if (channel != null) return channel;
		}
		throw new IOException("The helper on the computer did not start. Log: " + log);
	}

	private static String java() {
		// Not the resolved path: that one changes with updates of Java.
		return Files.exists(Path.of("/usr/bin/java")) ? "/usr/bin/java" : ProcessHandle.current().info().command().orElse("java");
	}

	static String service(String java, Path folder, String user) {
		return """
				[Unit]
				Description=Minecraft server helper
				After=network-online.target mysql.service redis-server.service
				Wants=network-online.target

				[Service]
				User=%s
				# Without it, Java cannot use file names that are not in English.
				Environment=LC_ALL=C.UTF-8
				ExecStart=%s -Xmx128m -XX:+UseSerialGC -cp %s/current/* %s serve %s --wait
				Restart=always
				RestartSec=1
				# The Minecraft servers go on without the helper.
				KillMode=process

				[Install]
				WantedBy=multi-user.target
				""".formatted(user, java, folder, Main.class.getName(), folder);
	}

	private static SocketChannel await(Path folder, int seconds) throws InterruptedException {
		for (int i = 0; i < seconds * 10; i++) {
			Thread.sleep(100);
			var channel = open(folder);
			if (channel != null) return channel;
		}
		return null;
	}

	private static SocketChannel open(Path folder) {
		try {
			return SocketChannel.open(UnixDomainSocketAddress.of(folder.resolve("socket")));
		} catch (IOException e) {
			return null;
		}
	}

	private static String version(SocketChannel channel) throws IOException { return ask(channel, "version"); }

	private static String ask(SocketChannel channel, String op) throws IOException {
		channel.write(java.nio.ByteBuffer.wrap((new Gson().toJson(Map.of("op", op)) + "\n").getBytes(StandardCharsets.UTF_8)));
		var line = new java.io.ByteArrayOutputStream();
		var one = java.nio.ByteBuffer.allocate(1);
		// Byte by byte: a reader would take in what belongs to the app.
		while (channel.read(one) == 1 && one.get(0) != '\n') {
			line.write(one.get(0));
			one.clear();
		}
		var answer = JsonParser.parseString(line.toString(StandardCharsets.UTF_8));
		return answer.isJsonObject() && answer.getAsJsonObject().has("ok") ? answer.getAsJsonObject().get("ok").getAsString() : "";
	}

	private Main() {}
}
