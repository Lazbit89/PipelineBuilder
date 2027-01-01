package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/** SHA-256 of files and folders. */
final class Hashes {
	static String file(Path file) throws IOException {
		var digest = sha256();
		try (var in = new DigestInputStream(Files.newInputStream(file), digest)) {
			in.transferTo(java.io.OutputStream.nullOutputStream());
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	/** Every file's place and content. Refuses links, since what they lead to is not in the folder. */
	static String folder(Path folder) throws IOException {
		var digest = sha256();
		try (var files = Files.walk(folder)) {
			for (Path file : (Iterable<Path>) files.sorted()::iterator) {
				if (Files.isSymbolicLink(file)) throw new Stop("The folder contains a link, so it cannot be backed up: " + file);
				digest.update((folder.relativize(file) + "\0" + (Files.isDirectory(file) ? "" : file(file)) + "\0").getBytes(StandardCharsets.UTF_8));
			}
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	/** The jars that lie directly in a plugins folder. */
	static Map<String, String> jars(Path plugins) throws IOException {
		var hashes = new TreeMap<String, String>();
		if (!Files.isDirectory(plugins)) return hashes;
		try (var files = Files.newDirectoryStream(plugins, "*.jar")) {
			for (Path file : files) hashes.put(file.getFileName().toString(), file(file));
		}
		return hashes;
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private Hashes() {}
}
