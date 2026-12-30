package org.lazberry.rehearsal.app;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Which server to rehearse on.
 * @param ssh user@host
 * @param folder on that computer, holds config.json and, when the databases need passwords, env.sh
 */
record Settings(String name, String ssh, String folder) {
	static Settings read(Path file) throws IOException {
		if (!Files.exists(file)) throw new IOException("설정 파일이 없습니다: " + file);
		Settings settings;
		try {
			settings = new Gson().fromJson(Files.readString(file), Settings.class);
		} catch (JsonParseException e) {
			throw new IOException("설정 파일을 읽을 수 없습니다: " + file, e);
		}
		if (settings == null || settings.name == null || settings.ssh == null || settings.folder == null)
			throw new IOException("설정 파일에 name, ssh, folder가 모두 있어야 합니다: " + file);
		// Both end up on a command line.
		if (!settings.ssh.matches("[A-Za-z0-9_][A-Za-z0-9_.@-]*")) throw new IOException("ssh 주소에 쓸 수 없는 글자가 있습니다: " + settings.ssh);
		if (!settings.folder.matches("[A-Za-z0-9_/][A-Za-z0-9_./-]*")) throw new IOException("folder에 쓸 수 없는 글자가 있습니다: " + settings.folder);
		return settings;
	}
}
