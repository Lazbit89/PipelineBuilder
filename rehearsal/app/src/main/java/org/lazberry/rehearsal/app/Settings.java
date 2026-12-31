package org.lazberry.rehearsal.app;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * How to reach the server's computer.
 * @param ssh user@host or user@host:port
 * @param folder on that computer, holds all we put there
 */
record Settings(String ssh, String folder) {
	Settings {
		// Both end up on a command line.
		if (ssh == null || !ssh.matches("[A-Za-z0-9_][A-Za-z0-9_.@-]*(:\\d{1,5})?")) throw new IllegalArgumentException("주소를 사용자@주소 형식으로 적어 주세요. 예: me@192.168.0.10");
		if (folder == null || !folder.matches("[A-Za-z0-9_/][A-Za-z0-9_./-]*")) throw new IllegalArgumentException("folder에 쓸 수 없는 글자가 있습니다: " + folder);
	}

	/** Null when no computer has been connected yet. */
	static Settings read(Path file) throws IOException {
		if (!Files.exists(file)) return null;
		try {
			var settings = new Gson().fromJson(Files.readString(file), Settings.class);
			if (settings == null) throw new IOException("설정 파일이 비어 있습니다: " + file);
			return settings;
		} catch (JsonParseException | IllegalArgumentException e) {
			throw new IOException("설정 파일을 읽을 수 없습니다: " + file + "\n" + e.getMessage(), e);
		}
	}

	void write(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		Files.writeString(file, new Gson().toJson(this));
	}

	String target() { return ssh.replaceFirst(":\\d+$", ""); }

	/** Empty when the address does not say. */
	String port() { return ssh.contains(":") ? ssh.substring(ssh.lastIndexOf(':') + 1) : ""; }

	/** As the user would type it. */
	String command() { return "ssh " + (port().isEmpty() ? "" : "-p " + port() + " ") + target(); }
}
