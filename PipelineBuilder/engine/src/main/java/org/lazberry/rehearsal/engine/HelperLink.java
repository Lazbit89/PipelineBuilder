package org.lazberry.rehearsal.engine;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Starts and stops one server through the helper, which may be replaced or end at any moment. */
final class HelperLink {
	/** @param status OFF, STARTING, ON or STOPPING; @param startedAt tells one start from the next */
	record Server(String id, String folder, String status, long startedAt) {}

	private record State(List<Server> servers) {}

	private final Path folder;
	private final String id;

	/** @param folder the helper's; @param id the server's */
	HelperLink(Path folder, String id) {
		this.folder = folder;
		this.id = id;
	}

	Server server() throws IOException, InterruptedException {
		// Asking twice does no harm, so a helper that is being replaced is waited for.
		for (int attempt = 0; ; attempt++) {
			try {
				return new Gson().fromJson(ask("state").get("ok"), State.class).servers.stream().filter(server -> server.id.equals(id)).findFirst()
						.orElseThrow(() -> new Stop("This server is not registered."));
			} catch (IOException e) {
				if (attempt == 60) throw new IOException("The helper on the computer does not answer.", e);
				if (attempt % 10 == 5) launch();
				Thread.sleep(500);
			}
		}
	}

	/** Refusals come back as {@link Stop}. A lost answer is not one: look at {@link #server} to see what became of it. */
	void order(String op) throws IOException { order(op, null); }

	void order(String op, String line) throws IOException {
		var answer = ask(op, line);
		if (answer.has("error")) throw new Stop(answer.get("error").getAsString());
	}

	/** What the server printed since it was last started. */
	Path console() { return folder.resolve("run").resolve(id).resolve("console.log"); }

	private JsonObject ask(String op) throws IOException {
		return ask(op, null);
	}

	private JsonObject ask(String op, String line) throws IOException {
		var request = new JsonObject();
		request.addProperty("op", op);
		request.addProperty("id", id);
		request.addProperty("from", 0);
		request.addProperty("deploy", true);
		if (line != null) request.addProperty("line", line);
		try (var channel = SocketChannel.open(UnixDomainSocketAddress.of(folder.resolve("socket")));
		     var in = new BufferedReader(Channels.newReader(channel, StandardCharsets.UTF_8))) {
			channel.write(java.nio.ByteBuffer.wrap((request + "\n").getBytes(StandardCharsets.UTF_8)));
			String answer = in.readLine();
			if (answer == null) throw new IOException("no answer");
			return JsonParser.parseString(answer).getAsJsonObject();
		}
	}

	/** Without the app there may be nobody else to bring the helper back. A second one ends by itself. */
	private void launch() throws IOException {
		if (!Files.exists(folder.resolve("current"))) return;
		new ProcessBuilder("setsid", "java", "-Xmx128m", "-XX:+UseSerialGC", "-cp", folder.resolve("current") + "/*", "org.lazberry.rehearsal.helper.Main", "serve", folder.toString())
				.redirectInput(new File("/dev/null")).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(folder.resolve("helper.log").toFile())).start();
	}
}
