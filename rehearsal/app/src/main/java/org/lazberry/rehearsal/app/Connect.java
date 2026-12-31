package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Finds out what is missing before a server's computer can be used, one thing at a time. Never handles a password. */
final class Connect {
	/** @param need TRUST: look at the fingerprint in text and agree; KEY: run the command in a terminal; NOTHING: connected; else FAILED */
	record Answer(String need, String text, String command) {}

	private static final Pattern JAVA = Pattern.compile("version \"(\\d+)");

	private final Path sshFolder;
	/** The host key the user was shown, so that exactly this one gets trusted. */
	private String shownFor, shownKey;

	Connect(Path sshFolder) { this.sshFolder = sshFolder; }

	/** @param trust the user agreed to the fingerprint of the last answer */
	synchronized Answer attempt(Settings settings, boolean trust) throws IOException, InterruptedException {
		if (trust && settings.ssh().equals(shownFor)) {
			Files.createDirectories(sshFolder);
			Files.writeString(sshFolder.resolve("known_hosts"), "\n" + shownKey, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		shownFor = shownKey = null;
		var process = Remote.ssh(settings, List.of(), "uname -s; java -version 2>&1; command -v setsid mkfifo bash; mkdir -p -m 700 " + settings.folder() + " && echo made", null);
		process.getOutputStream().close();
		String said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		return process.waitFor() == 255 ? refused(settings, said) : judge(said);
	}

	private Answer refused(Settings settings, String said) throws IOException, InterruptedException {
		if (said.contains("IDENTIFICATION HAS CHANGED"))
			return new Answer("FAILED", "The computer at this address is not the one you connected to before. If you reinstalled it, delete the old record with the command below and connect again. If not, do not connect.",
					"ssh-keygen -R " + (settings.port().isEmpty() ? host(settings) : "\"[" + host(settings) + "]:" + settings.port() + "\""));
		if (said.contains("Host key verification failed")) return fingerprint(settings);
		if (said.contains("Permission denied")) {
			String key = publicKey();
			return key == null
					? new Answer("KEY", "This PC has no SSH key yet. Run the command below in PowerShell and press Enter at every question. Then press Connect again.", "ssh-keygen -t ed25519")
					: new Answer("KEY", "The computer does not know the key of this PC yet. Run the command below once in PowerShell and type the password of the computer there. Then press Connect again.",
					settings.command() + " \"umask 077; mkdir -p ~/.ssh; echo >> ~/.ssh/authorized_keys; echo '" + key + "' >> ~/.ssh/authorized_keys\"");
		}
		return new Answer("FAILED", "Could not connect. Check the address and that the computer is on.\n" + said.strip(), null);
	}

	/** Lets ssh write the key it was given into a file of its own, which decides nothing yet. */
	private Answer fingerprint(Settings settings) throws IOException, InterruptedException {
		Path folder = Files.createTempDirectory("rehearsal");
		Path known = folder.resolve("known");
		try {
			// A relative name, since a path with a space would need quotes that ssh and Windows read differently.
			var process = Remote.ssh(settings, List.of("-o", "StrictHostKeyChecking=accept-new", "-o", "UserKnownHostsFile=known", "-o", "HashKnownHosts=no"), "true", folder);
			process.getOutputStream().close();
			process.getInputStream().readAllBytes();
			process.waitFor();
			if (!Files.exists(known)) return new Answer("FAILED", "Could not verify the identity of the computer.", null);
			var print = new ProcessBuilder("ssh-keygen", "-lf", "known").directory(folder.toFile()).redirectErrorStream(true).start();
			String[] parts = new String(print.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip().split(" ");
			if (print.waitFor() != 0 || parts.length < 2) return new Answer("FAILED", "Could not verify the identity of the computer.", null);
			shownFor = settings.ssh();
			shownKey = Files.readString(known);
			return new Answer("TRUST", parts[1], null);
		} finally {
			Files.deleteIfExists(known);
			Files.delete(folder);
		}
	}

	static Answer judge(String said) {
		if (!said.startsWith("Linux")) return new Answer("FAILED", "Only Linux computers are supported for now.\n" + said.strip(), null);
		var java = JAVA.matcher(said);
		if (!java.find() || Integer.parseInt(java.group(1)) < 21)
			return new Answer("FAILED", "The computer needs Java 21 or newer. On Ubuntu, install it there with the command below.", "sudo apt install openjdk-21-jre-headless");
		var missing = new ArrayList<>(List.of("setsid", "mkfifo", "bash"));
		missing.removeIf(name -> said.contains("/" + name + "\n"));
		if (!missing.isEmpty()) return new Answer("FAILED", "Programs are missing on the computer: " + String.join(", ", missing), null);
		if (!said.strip().endsWith("made")) return new Answer("FAILED", "Could not create a folder on the computer.\n" + said.strip(), null);
		return new Answer("NOTHING", "", null);
	}

	private static String host(Settings settings) { return settings.target().substring(settings.target().lastIndexOf('@') + 1); }

	/** Without its comment, which could hold anything. */
	private String publicKey() throws IOException {
		for (String name : List.of("id_ed25519.pub", "id_ecdsa.pub", "id_rsa.pub")) {
			Path file = sshFolder.resolve(name);
			if (!Files.exists(file)) continue;
			var key = Pattern.compile("^[a-z0-9@.-]+ [A-Za-z0-9+/=]+").matcher(Files.readString(file));
			if (key.find()) return key.group();
		}
		return null;
	}
}
