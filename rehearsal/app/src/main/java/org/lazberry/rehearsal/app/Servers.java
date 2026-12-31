package org.lazberry.rehearsal.app;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/** Talks to the helper on the server's computer over one ssh connection, opened when first needed and again after it breaks. */
final class Servers {
	private final Remote remote;
	private final List<Path> helper;
	private Process connection;
	private BufferedReader answers;

	/** @param helper the helper's jars, helper.jar first */
	Servers(Remote remote, List<Path> helper) {
		this.remote = remote;
		this.helper = helper;
	}

	/** @param request JSON, passed on as it is: the helper checks it; @return the answer's JSON */
	synchronized String ask(String request) throws Exception {
		JsonObject json = JsonParser.parseString(request).getAsJsonObject(); // also puts it on one line
		// Only the app replaces the helper.
		if (json.has("op") && json.get("op").getAsString().equals("exit")) throw new IOException("There is no such request.");
		if (connection == null || !connection.isAlive()) connect();
		String answer;
		try {
			var out = connection.getOutputStream();
			out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
			out.flush();
			answer = answers.readLine();
		} catch (IOException e) {
			answer = null;
		}
		if (answer == null) {
			connection.destroy();
			connection = null;
			// Not sent again: a command may already have been carried out.
			throw new IOException("The connection to the computer was lost. The servers keep running.");
		}
		var result = JsonParser.parseString(answer).getAsJsonObject();
		if (result.has("error")) throw new IOException(result.get("error").getAsString());
		return result.get("ok").toString();
	}

	/** The next request goes to the computer that is connected then. */
	synchronized void disconnect() {
		if (connection != null) connection.destroy();
		connection = null;
	}

	private void connect() throws Exception {
		String folder = remote.install("helper", helper);
		var process = remote.talk("mkdir -p -m 700 helper && exec java -Xmx32m -XX:+UseSerialGC -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp '" + folder
				+ "/*' org.lazberry.rehearsal.helper.Main connect helper");
		var reader = new BufferedReader(process.inputReader(StandardCharsets.UTF_8));
		var said = new StringBuilder();
		for (String line; (line = reader.readLine()) != null; ) {
			if (line.equals("ready")) {
				connection = process;
				answers = reader;
				return;
			}
			said.append(line).append('\n');
		}
		throw new IOException(remote.problem(process.waitFor(), said.toString()));
	}
}
