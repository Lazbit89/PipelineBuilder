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
			return new Answer("FAILED", "이 주소의 컴퓨터가 전에 연결했던 컴퓨터와 다릅니다. 서버컴을 새로 설치했다면 아래 명령으로 옛 기록을 지운 뒤 다시 연결하세요. 그런 적이 없다면 연결하지 마세요.",
					"ssh-keygen -R " + (settings.port().isEmpty() ? host(settings) : "\"[" + host(settings) + "]:" + settings.port() + "\""));
		if (said.contains("Host key verification failed")) return fingerprint(settings);
		if (said.contains("Permission denied")) {
			String key = publicKey();
			return key == null
					? new Answer("KEY", "이 PC에 접속용 열쇠가 없습니다. PowerShell에서 아래 명령을 실행하고, 묻는 것에는 모두 Enter를 누르세요. 끝나면 다시 연결을 누르세요.", "ssh-keygen -t ed25519")
					: new Answer("KEY", "서버컴이 이 PC의 열쇠를 아직 모릅니다. PowerShell에서 아래 명령을 한 번 실행하고, 서버컴 비밀번호는 그 창에 입력하세요. 끝나면 다시 연결을 누르세요.",
					settings.command() + " \"umask 077; mkdir -p ~/.ssh; echo >> ~/.ssh/authorized_keys; echo '" + key + "' >> ~/.ssh/authorized_keys\"");
		}
		return new Answer("FAILED", "서버컴에 연결하지 못했습니다. 주소가 맞는지, 서버컴이 켜져 있는지 확인하세요.\n" + said.strip(), null);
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
			if (!Files.exists(known)) return new Answer("FAILED", "서버컴의 신원을 확인하지 못했습니다.", null);
			var print = new ProcessBuilder("ssh-keygen", "-lf", "known").directory(folder.toFile()).redirectErrorStream(true).start();
			String[] parts = new String(print.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip().split(" ");
			if (print.waitFor() != 0 || parts.length < 2) return new Answer("FAILED", "서버컴의 신원을 확인하지 못했습니다.", null);
			shownFor = settings.ssh();
			shownKey = Files.readString(known);
			return new Answer("TRUST", parts[1], null);
		} finally {
			Files.deleteIfExists(known);
			Files.delete(folder);
		}
	}

	static Answer judge(String said) {
		if (!said.startsWith("Linux")) return new Answer("FAILED", "지금은 리눅스 서버컴만 지원합니다.\n" + said.strip(), null);
		var java = JAVA.matcher(said);
		if (!java.find() || Integer.parseInt(java.group(1)) < 21)
			return new Answer("FAILED", "서버컴에 Java 21 이상이 필요합니다. 우분투라면 서버컴에서 아래 명령으로 설치하세요.", "sudo apt install openjdk-21-jre-headless");
		var missing = new ArrayList<>(List.of("setsid", "mkfifo", "bash"));
		missing.removeIf(name -> said.contains("/" + name + "\n"));
		if (!missing.isEmpty()) return new Answer("FAILED", "서버컴에 필요한 프로그램이 없습니다: " + String.join(", ", missing), null);
		if (!said.strip().endsWith("made")) return new Answer("FAILED", "서버컴에 폴더를 만들지 못했습니다.\n" + said.strip(), null);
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
