package org.lazberry.rehearsal.helper;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Copies one server's folder into {@code <folder>-backups} and puts a copy back. The work runs on its own thread; what
 * touches the server is done under the helper's lock. Databases are not in it.
 */
final class Backups {
	static final int HOURS = 6, KEEP = 7;
	/** time, cause, size of what was packed in MB */
	private static final Pattern PACKED = Pattern.compile("(\\d{13})-(auto|manual)-(\\d{1,9})\\.tar\\.(?:zst|gz)");
	/** The folder as it was before a backup was put back. */
	private static final Pattern BEFORE = Pattern.compile("(\\d{13})-(before)");
	private static final long RETRY = 10 * 60_000, SPARE_MB = 2048;
	private static final int ANSWER_SECONDS = 60, SAVE_SECONDS = 300;

	/** @param bytes 0 for a folder */
	record Item(String file, long time, String cause, long bytes) {}

	private final GameServer server;
	private final Object lock;
	private final Path home;
	private volatile Path writing;
	/** backup, restore or null */
	private volatile String job;
	private volatile String problem;
	private volatile long last;
	private long retryAt;

	/** @param lock what guards the server */
	Backups(GameServer server, Object lock) throws IOException {
		this.server = server;
		this.lock = lock;
		home = Path.of(server.entry.folder() + "-backups");
		last = newest(list());
	}

	/** What is going on, or null. */
	String job() { return job; }

	/** Why the last one failed, or null. */
	String problem() { return problem; }

	/** When the newest backup was made, or 0. */
	long last() { return last; }

	String folder() { return home.toString(); }

	/** How much has been written so far. */
	long written() {
		Path file = writing;
		return file == null ? 0 : file.toFile().length();
	}

	boolean restoring() { return "restore".equals(job); }

	/** Newest first. */
	List<Item> list() throws IOException {
		var items = new ArrayList<Item>();
		if (!Files.isDirectory(home)) return items;
		try (var files = Files.newDirectoryStream(home)) {
			for (Path file : files) {
				var packed = PACKED.matcher(file.getFileName().toString());
				var before = BEFORE.matcher(file.getFileName().toString());
				if (packed.matches()) items.add(new Item(packed.group(), Long.parseLong(packed.group(1)), packed.group(2), Files.size(file)));
				else if (before.matches()) items.add(new Item(before.group(), Long.parseLong(before.group(1)), before.group(2), 0));
			}
		}
		items.sort(Comparator.comparingLong(Item::time).reversed());
		return items;
	}

	private static long newest(List<Item> items) {
		return items.stream().filter(item -> item.bytes > 0).mapToLong(Item::time).max().orElse(0);
	}

	/** Once a second, under the lock. */
	void tick() throws IOException {
		long now = System.currentTimeMillis();
		if (job != null || server.entry.backupHours() == 0 || now < retryAt || !due(now, last, server.entry.backupHours(), server.alive(), server.lastOutput())) return;
		if (server.status() != GameServer.Status.ON && server.alive() || server.busy()) return;
		begin("auto");
	}

	/** A server that is off gets one more after it ended, and then none that would only repeat it. */
	static boolean due(long now, long last, int hours, boolean running, long lastOutput) {
		return last == 0 || now - last >= TimeUnit.HOURS.toMillis(hours) && (running || lastOutput > last);
	}

	/** The user's own. */
	void now() throws IOException {
		idle();
		if (server.alive() && server.status() != GameServer.Status.ON) throw new IOException("The server is starting or stopping. Try again when it is done.");
		begin("manual");
	}

	private void idle() throws IOException {
		if (job != null) throw new IOException(restoring() ? "A backup is being restored. Try again when it is done." : "A backup is being made. Try again when it is done.");
		if (server.busy()) throw new IOException("A deploy is running. Try again when it is done.");
	}

	private void begin(String cause) {
		run("backup", () -> pack(cause));
	}

	private interface Work { void run() throws IOException, InterruptedException; }

	private void run(String name, Work work) {
		job = name;
		problem = null;
		Thread.ofPlatform().daemon().start(() -> {
			try {
				work.run();
			} catch (IOException | InterruptedException | RuntimeException e) {
				problem = (name.equals("backup") ? "Could not make the backup. " : "Could not restore the backup. ") + (e.getMessage() == null ? e.toString() : e.getMessage());
				retryAt = System.currentTimeMillis() + RETRY;
			} finally {
				job = null;
			}
		});
	}

	private void pack(String cause) throws IOException, InterruptedException {
		Path folder = Path.of(server.entry.folder());
		prepare();
		long megabytes = megabytes(folder);
		space(megabytes);
		long startedAt;
		boolean on;
		synchronized (lock) {
			on = server.alive();
			startedAt = server.startedAt();
			if (!on) GameServer.checkUnused(folder);
		}
		boolean zstd = Files.isExecutable(Path.of("/usr/bin/zstd"));
		long time = System.currentTimeMillis();
		String name = time + "-" + cause + "-" + megabytes + ".tar." + (zstd ? "zst" : "gz");
		Path part = home.resolve(name + ".part");
		boolean paused = false;
		try {
			if (on && Files.exists(folder.resolve("server.properties"))) {
				long from;
				synchronized (lock) {
					from = server.consoleEnd();
					server.freeze(ProcessHandle.current().pid());
				}
				paused = true;
				pause(from, startedAt);
			}
			writing = part;
			tar(List.of("--create", "--file=" + part, "--use-compress-program=" + (zstd ? "zstd -1 -q" : "gzip -1"), "--anchored",
					"--exclude=./logs", "--exclude=./.deleted", "--exclude=./cache", "--exclude=./crash-reports", "--directory=" + folder, "."), () -> same(on, startedAt));
			Files.move(part, home.resolve(name));
			last = time;
		} finally {
			writing = null;
			Files.deleteIfExists(part);
			if (paused) resume(startedAt);
		}
		// Only what we made ourselves, and only now that a newer one is there.
		var old = list().stream().filter(item -> item.cause.equals("auto")).skip(server.entry.backupKeep()).toList();
		for (var item : old) Files.delete(home.resolve(item.file));
	}

	/** The folder, for the user alone: it will hold player data and passwords. Without what an interrupted run left. */
	private void prepare() throws IOException {
		if (!Files.isDirectory(home)) Files.createDirectory(home, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
		try (var files = Files.newDirectoryStream(home, "*.part")) {
			for (Path file : files) Files.delete(file);
		}
	}

	private void space(long megabytes) throws IOException {
		long free = Files.getFileStore(home).getUsableSpace() >> 20;
		if (free < megabytes + SPARE_MB) throw new IOException("Not enough free space on the computer. Needed: %,dMB, free: %,dMB".formatted(megabytes + SPARE_MB, free));
	}

	private static long megabytes(Path folder) throws IOException {
		long[] bytes = {0};
		Files.walkFileTree(folder, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
				bytes[0] += attributes.size();
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; } // tar decides
		});
		return (bytes[0] >> 20) + 1;
	}

	private interface Check { void run() throws IOException; }

	/** A copy of a server that starts or stops meanwhile would be half old and half new. */
	private void same(boolean on, long startedAt) throws IOException {
		synchronized (lock) {
			if (on != server.alive() || server.startedAt() != startedAt || on && server.status() != GameServer.Status.ON)
				throw new IOException("The backup was given up because the server started or stopped meanwhile.");
		}
	}

	private void tar(List<String> arguments, Check check) throws IOException, InterruptedException {
		var command = new ArrayList<>(List.of("nice", "-n", "10", "tar"));
		command.addAll(arguments);
		Path errors = home.resolve("tar.log");
		var builder = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(errors.toFile());
		builder.environment().put("LC_ALL", "C");
		var tar = builder.start();
		try {
			do check.run(); while (!tar.waitFor(300, TimeUnit.MILLISECONDS));
			check.run();
			// 1: a running server changed or removed a file of its own meanwhile, like a log.
			if (tar.exitValue() > 1 || tar.exitValue() == 1 && arguments.contains("--extract"))
				throw new IOException(Files.readString(errors).lines().filter(line -> !line.contains("Exiting with")).findFirst().orElse("tar " + tar.exitValue()));
		} finally {
			tar.destroy();
			Files.deleteIfExists(errors);
		}
	}

	/** Has the frozen server write everything to disk. */
	private void pause(long from, long startedAt) throws IOException, InterruptedException {
		if (await(from, "Automatic saving is now disabled|Saving is already turned off", ANSWER_SECONDS, startedAt).startsWith("Saving")) {
			synchronized (lock) {
				server.thaw(false);
			}
			throw new IOException("World saving is already off. If no other backup is running, type save-on in the console.");
		}
		synchronized (lock) {
			from = server.consoleEnd();
			server.send("save-all flush");
		}
		await(from, "Saved the game", SAVE_SECONDS, startedAt);
	}

	private void resume(long startedAt) throws IOException, InterruptedException {
		long from;
		synchronized (lock) {
			if (!server.frozen()) return;
			from = server.consoleEnd();
			boolean ours = server.alive() && server.startedAt() == startedAt;
			server.thaw(ours);
			if (!ours || server.status() != GameServer.Status.ON) return; // a stop saves everything by itself
		}
		try {
			await(from, "Automatic saving is now enabled|Saving is already turned on", ANSWER_SECONDS, startedAt);
		} catch (IOException e) {
			synchronized (lock) {
				if (!server.alive() || server.startedAt() != startedAt || server.status() != GameServer.Status.ON) return;
			}
			throw new IOException("Could not tell whether world saving is on again. Type save-on in the console.");
		}
	}

	private String await(long from, String answers, int seconds, long startedAt) throws IOException, InterruptedException {
		// The server's own answer, not a player who writes the same.
		var line = Pattern.compile("(?m)^\\[[\\d:]+ INFO]: (" + answers + ")\\s*$");
		var seen = new StringBuilder();
		for (long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); System.nanoTime() < until; Thread.sleep(200)) {
			synchronized (lock) {
				for (GameServer.Chunk chunk; !(chunk = server.console(from)).text().isEmpty() && chunk.next() != from; from = chunk.next()) seen.append(chunk.text());
			}
			var found = line.matcher(seen.toString().replaceAll("\u001B\\[[;\\d]*m", ""));
			if (found.find()) return found.group(1);
			same(true, startedAt);
		}
		throw new IOException("The server did not answer the save command within " + seconds + " seconds.");
	}

	/** Checks what it can right away. The present folder is moved aside, never deleted. */
	void restore(String name) throws IOException {
		idle();
		var packed = PACKED.matcher(name);
		Path from = item(name), folder = Path.of(server.entry.folder());
		if (server.alive()) throw new IOException("Stop the server before you restore a backup.");
		GameServer.checkUnused(folder);
		if (packed.matches()) space(Long.parseLong(packed.group(3)));
		run("restore", () -> {
			Path next = from;
			if (packed.matches()) {
				next = home.resolve("restoring");
				if (Files.exists(next)) delete(next);
				Files.createDirectory(next);
				tar(List.of("--extract", "--preserve-permissions", "--file=" + from, "--directory=" + next), () -> {});
				if (!Files.exists(next.resolve("server.properties")) && !Files.exists(next.resolve("velocity.toml"))) throw new IOException("There are no server files in this backup.");
			}
			synchronized (lock) {
				if (server.alive()) throw new IOException("The server started while the backup was being restored.");
				GameServer.checkUnused(folder);
				Path aside = home.resolve(System.currentTimeMillis() + "-before");
				Files.move(folder, aside);
				try {
					Files.move(next, folder);
				} catch (IOException | RuntimeException e) {
					Files.move(aside, folder);
					throw e;
				}
			}
		});
	}

	void delete(String name) throws IOException {
		idle();
		delete(item(name));
		last = newest(list());
	}

	/** By its exact name only, so nothing outside our folder can be meant. */
	private Path item(String name) throws IOException {
		if (!PACKED.matcher(name).matches() && !BEFORE.matcher(name).matches() || !Files.exists(home.resolve(name))) throw new IOException("There is no such backup.");
		return home.resolve(name);
	}

	/** Does not follow links. */
	private static void delete(Path path) throws IOException {
		Files.walkFileTree(path, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				Files.delete(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path folder, IOException error) throws IOException {
				if (error != null) throw error;
				Files.delete(folder);
				return FileVisitResult.CONTINUE;
			}
		});
	}
}
