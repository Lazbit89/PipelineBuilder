package org.lazberry.rehearsal.app;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;

/** The server's computer, reached with the ssh program and the keys the user already has. */
final class Remote {
	private volatile Settings settings;

	/** @param settings null until a computer is connected */
	Remote(Settings settings) { this.settings = settings; }

	/** Null until a computer is connected. */
	Settings settings() { return settings; }

	void use(Settings next) { settings = next; }

	private Settings connected() throws IOException {
		Settings now = settings;
		if (now == null) throw new IOException("The computer is not connected yet.");
		return now;
	}

	/** For the user to run: it needs their password on the server's computer. */
	String setup() {
		if (settings == null) return null;
		return settings.command().replaceFirst("ssh", "ssh -t") + " \"sudo cp " + settings.folder() + "/helper/mc-helper.service /etc/systemd/system/ && sudo systemctl daemon-reload && sudo systemctl enable --now mc-helper\"";
	}

	/**
	 * Copies a program over, unless it is there. The folder is named after what is in the jars, so what is still running keeps its own.
	 * @return the folder
	 */
	synchronized String install(String name, List<Path> jars) throws Exception {
		// shortcut: old versions stay on the server, a few MB each; clean up when versions are released.
		var hash = MessageDigest.getInstance("SHA-256");
		for (Path jar : jars) hash.update(Files.readAllBytes(jar));
		String folder = name + "-" + HexFormat.of().formatHex(hash.digest()).substring(0, 16);
		if (run("test -f " + folder + "/ready", line -> {}) != 0) {
			output("umask 077; mkdir -p " + folder);
			for (Path jar : jars) upload(jar, folder + "/" + jar.getFileName());
			output("touch " + folder + "/ready");
		}
		return folder;
	}

	/** Runs a command that reads what we write to it. */
	Process talk(String command) throws IOException { return ssh("cd " + connected().folder() + " && " + command); }

	/** Runs a bash script in the rehearsal folder. */
	Process start(String script) throws IOException {
		Process process = ssh("bash -s");
		// Closing the input is what ends the script. Everything in it has to be a constant or a checked name.
		try (var input = process.getOutputStream()) {
			input.write(("cd " + connected().folder() + " || exit 97\n" + script + "\n").getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			// ssh is already gone; its output says why.
		}
		return process;
	}

	/** @return the exit code */
	int run(String script, Consumer<String> line) throws IOException, InterruptedException {
		Process process = start(script);
		read(process, line);
		return process.waitFor();
	}

	String output(String script) throws IOException, InterruptedException {
		var text = new StringBuilder();
		int code = run(script, line -> text.append(line).append('\n'));
		if (code != 0) throw new IOException(problem(code, text.toString()));
		return text.toString();
	}

	void upload(Path file, String target) throws IOException, InterruptedException {
		Process process = ssh("cat > " + connected().folder() + "/" + target);
		String message;
		try (InputStream in = Files.newInputStream(file); var out = process.getOutputStream()) {
			in.transferTo(out);
		} catch (IOException e) {
			// ssh is already gone; its output says why.
		}
		message = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		int code = process.waitFor();
		if (code != 0) throw new IOException(problem(code, message));
	}

	static void read(Process process, Consumer<String> line) throws IOException {
		try (var reader = new BufferedReader(process.inputReader(StandardCharsets.UTF_8))) {
			for (String text; (text = reader.readLine()) != null; ) line.accept(text);
		}
	}

	String problem(int code, String output) {
		return switch (code) {
			case 255 -> "Could not connect to the computer (" + settings.ssh() + "). Check that it is on.\n" + output.strip();
			case 97 -> "The rehearsal folder is missing on the computer: " + settings.folder();
			default -> "A command failed on the computer (" + code + ").\n" + output.strip();
		};
	}

	private Process ssh(String command) throws IOException { return ssh(connected(), List.of(), command, null); }

	/** @param folder to run ssh in, or null */
	static Process ssh(Settings settings, List<String> options, String command, Path folder) throws IOException {
		return prepare(settings, options, command).directory(folder == null ? null : folder.toFile()).start();
	}

	/** @param options win over ours, since ssh takes the first it sees */
	static ProcessBuilder prepare(Settings settings, List<String> options, String command) {
		var line = new ArrayList<>(List.of("ssh"));
		line.addAll(options);
		line.addAll(List.of("-o", "BatchMode=yes", "-o", "ConnectTimeout=8", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=4"));
		if (!settings.key().isEmpty()) line.addAll(List.of("-i", settings.key(), "-o", "IdentitiesOnly=yes"));
		if (!settings.port().isEmpty()) line.addAll(List.of("-p", settings.port()));
		line.addAll(List.of(settings.target(), command));
		return new ProcessBuilder(line).redirectErrorStream(true);
	}
}
