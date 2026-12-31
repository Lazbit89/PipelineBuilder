package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Copies server folders and removes them again. */
final class Clone {
	private static final String MARKER = ".rehearsal";

	/** Makes a folder that {@link #delete} is allowed to remove. */
	static Path createMarked(Path folder) throws IOException {
		Files.createDirectories(folder);
		Files.writeString(folder.resolve(MARKER), "");
		// It will hold player data and passwords.
		var view = Files.getFileAttributeView(folder, java.nio.file.attribute.PosixFileAttributeView.class);
		if (view != null) view.setPermissions(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
		return folder;
	}

	static boolean isMarked(Path folder) { return Files.isRegularFile(folder.resolve(MARKER)); }

	static void copy(Path from, Path to, Set<String> skipFolders) throws IOException {
		Files.walkFileTree(from, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) throws IOException {
				Path relative = from.relativize(folder);
				if (skipFolders.contains(relative.toString())) return FileVisitResult.SKIP_SUBTREE;
				Files.createDirectories(to.resolve(relative));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				if (file.endsWith("session.lock")) return FileVisitResult.CONTINUE;
				try {
					Files.copy(file, to.resolve(from.relativize(file)), StandardCopyOption.COPY_ATTRIBUTES);
				} catch (NoSuchFileException e) {
					return visitFileFailed(file, e);
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException error) throws IOException { return gone(file, error); }
		});
	}

	/** A running server removes files of its own while they are read. */
	static FileVisitResult gone(Path file, IOException error) throws IOException {
		if (error instanceof NoSuchFileException && Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return FileVisitResult.CONTINUE;
		throw error;
	}

	static void delete(Path folder) throws IOException {
		if (!isMarked(folder)) throw new IOException("not made by the rehearsal: " + folder);
		Files.walkFileTree(folder, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				// The marker goes last, or an interrupted delete could never be finished.
				if (file.equals(folder.resolve(MARKER))) return FileVisitResult.CONTINUE;
				file.toFile().setWritable(true);
				Files.delete(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path visited, IOException error) throws IOException {
				if (error != null) throw error;
				if (visited.equals(folder)) Files.delete(folder.resolve(MARKER));
				Files.delete(visited);
				return FileVisitResult.CONTINUE;
			}
		});
	}

	/** Keeps the copy to itself: no visitors, no pausing, no native networking, no self-restart. */
	static void isolate(Path server) throws IOException {
		int port;
		try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			port = socket.getLocalPort();
		}
		var settings = new LinkedHashMap<>(Map.of(
				"server-ip", "127.0.0.1",
				"server-port", "" + port,
				"pause-when-empty-seconds", "-1",
				"use-native-transport", "false"));
		Path properties = server.resolve("server.properties");
		var lines = new ArrayList<String>();
		if (Files.exists(properties)) lines.addAll(Files.readAllLines(properties, StandardCharsets.UTF_8));
		lines.removeIf(line -> settings.keySet().stream().anyMatch(key -> line.strip().matches(key + "\\s*[=:].*")));
		settings.forEach((key, value) -> lines.add(key + "=" + value));
		Files.write(properties, lines);

		Path spigot = server.resolve("spigot.yml");
		String text = Files.exists(spigot) ? Files.readString(spigot) : "settings:\n  restart-on-crash: false\n";
		Files.writeString(spigot, text.replaceAll("(?m)^(\\s*restart-on-crash:).*$", "$1 false"));
	}

	private Clone() {}
}
