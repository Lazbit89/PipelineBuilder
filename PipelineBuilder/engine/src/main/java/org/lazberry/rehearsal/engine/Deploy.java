package org.lazberry.rehearsal.engine;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Puts a rehearsed jar on the real server and takes it back when the server breaks.
 * Everything it did is in {@code deploys/<id>/}, so a later process can undo it.
 */
final class Deploy {
	/** DONE: the new version runs. REVERTED: the old one runs again. STOPPED: gave up before changing a file. FAILED: someone has to look. */
	enum Outcome { DONE, REVERTED, STOPPED, FAILED }

	/** An error of the server. */
	record Problem(String title, String text) {}

	/** deploy.json. {@code outcome} is null while it runs, and stays so if it is killed. */
	static final class Record {
		String id, rehearsal, plugin, oldVersion, newVersion, folder, oldJar, newJar, oldHash, newHash, configHash, step, message;
		Outcome outcome;
		long startedAt, endedAt;
		boolean wasOn, backedUp, changed, reverting;
		/** What broke, and what else was new but not the plugin's doing. */
		final List<Problem> problems = new ArrayList<>(), others = new ArrayList<>();
	}

	/** The parts of a rehearsal's result.json that count here. */
	private record Rehearsed(String plugin, String oldVersion, String newVersion, Verdict verdict, Logged old, @com.google.gson.annotations.SerializedName("new") Logged next,
	                         String jar, String oldJar, String sha256, Map<String, String> plugins) {}

	private record Logged(List<ConsoleLog.Problem> problems) {}

	/** Why the server counts as broken. */
	private static final class Broken extends Exception {
		Broken(String message) { super(message); }
	}

	private static final int STOP_SECONDS = 120, KEEP = 20;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private final Config config;
	private final Path server, plugins, folder;
	private final HelperLink helper;
	private final Times times;
	private Record record;

	/** Seconds. @param notice the players are warned ahead; @param start the server may take; @param watch to look on after that; @param korean the language of the warning */
	record Times(int notice, int start, int watch, boolean korean) {}

	private Deploy(Config config, HelperLink helper, String id, Times times) {
		this.config = config;
		this.helper = helper;
		this.times = times;
		server = config.serverFolder();
		plugins = server.resolve("plugins");
		folder = config.workFolder().resolve("deploys").resolve(id);
	}

	static Record deploy(Config config, HelperLink helper, String rehearsal, Times times) throws Exception {
		var deploy = new Deploy(config, helper, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")), times);
		return deploy.locked(() -> deploy.run(rehearsal));
	}

	static Record revert(Config config, HelperLink helper, String id, Times times) throws Exception {
		var deploy = new Deploy(config, helper, id, times);
		return deploy.locked(deploy::revertByHand);
	}

	private interface Job { void run() throws Exception; }

	private Record locked(Job job) throws Exception {
		Files.createDirectories(config.workFolder());
		try (var channel = FileChannel.open(config.workFolder().resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.tryLock()) {
			if (lock == null) throw new Stop("Another rehearsal or deploy is running on this server.");
			job.run();
			return record;
		}
	}

	// ---- forward

	private void run(String rehearsal) throws Exception {
		Clone.createMarked(folder);
		record = new Record();
		record.id = folder.getFileName().toString();
		record.rehearsal = rehearsal;
		record.startedAt = System.currentTimeMillis();
		try {
			step("Check");
			Path results = config.workFolder().resolve("results").resolve(rehearsal);
			Rehearsed rehearsed = check(results);
			var before = helper.server();
			record.wasOn = before.status().equals("ON");
			Set<String> known = known(rehearsed);
			boolean loads = started(results.resolve("new").resolve("console.log"), record.plugin);
			boolean loaded = record.oldJar != null && started(results.resolve("old").resolve("console.log"), record.plugin);
			save();
			remember();

			if (record.wasOn) {
				step("Notice");
				announce();
			}
			step("Shut down");
			stopServer(STOP_SECONDS);
			step("Back up");
			backUp(rehearsed);
			step("Swap");
			record.changed = true;
			save();
			try {
				swap(results.resolve("plugin.jar"));
				step("Start up");
				watch(known, loads);
			} catch (Exception e) {
				record.message = e instanceof Broken || e instanceof Stop ? e.getMessage() : "The deploy tool had a problem: " + e;
				if (!(e instanceof Broken || e instanceof Stop)) e.printStackTrace();
				revert(loaded);
				return;
			}
			end(Outcome.DONE, null);
		} catch (Stop | IOException e) {
			if (record.changed) throw e;
			giveUp(e.getMessage() == null ? e.toString() : e.getMessage());
		} finally {
			prune();
		}
	}

	/** Nothing on the server has been touched yet. */
	private void giveUp(String why) throws Exception {
		String more = "";
		if (record.wasOn) {
			String status = helper.server().status();
			if (status.equals("STOPPING")) more = "\nThe server may still be stopping. Check the console.";
			else if (status.equals("OFF")) {
				try {
					helper.order("start");
				} catch (Stop | IOException e) {
					more = "\nCould not start the server again. " + e.getMessage();
				}
			}
		}
		end(Outcome.STOPPED, why + more);
	}

	private Rehearsed check(Path results) throws Exception {
		if (!Files.isRegularFile(results.resolve("result.json"))) throw new Stop("There is no record of the rehearsal.");
		var rehearsed = GSON.fromJson(Files.readString(results.resolve("result.json")), Rehearsed.class);
		record.plugin = rehearsed.plugin;
		record.oldVersion = rehearsed.oldVersion;
		record.newVersion = rehearsed.newVersion;
		var level = rehearsed.verdict.level();
		if (level != Verdict.Level.PASS && level != Verdict.Level.CAUTION) throw new Stop("The verdict of the rehearsal is " + level.label + ", so it cannot be deployed.");
		if (rehearsed.sha256 == null || !Files.isRegularFile(results.resolve("plugin.jar"))) throw new Stop("This rehearsal did not keep the new JAR. Rehearse it again.");
		if (!Hashes.file(results.resolve("plugin.jar")).equals(rehearsed.sha256)) throw new Stop("The kept JAR differs from the rehearsed one. Rehearse it again.");
		if (!Hashes.jars(plugins).equals(rehearsed.plugins)) throw new Stop("The plugins of the server have changed since the rehearsal. Rehearse it again.");
		// The name becomes a folder's name, which gets replaced.
		record.folder = rehearsed.plugin.replace(' ', '_');
		if (!record.folder.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*")) throw new Stop("The plugin name has characters that cannot be used: " + rehearsed.plugin);
		record.newJar = rehearsed.jar;
		record.oldJar = rehearsed.oldJar;
		record.newHash = rehearsed.sha256;
		record.oldHash = record.oldJar == null ? null : rehearsed.plugins.get(record.oldJar);
		if (!record.newJar.equals(record.oldJar) && Files.exists(plugins.resolve(record.newJar)))
			throw new Stop("The server has a different plugin file with the same name: " + record.newJar);
		if (Files.isDirectory(plugins.resolve("update")))
			for (PluginJar waiting : PluginJar.in(plugins.resolve("update")))
				if (waiting.name().equals(rehearsed.plugin)) throw new Stop("plugins/update holds the same plugin, which would replace it at the start. Move it away first: " + waiting.file().getFileName());

		var now = helper.server();
		if (!Path.of(now.folder()).equals(server.toRealPath())) throw new Stop("The rehearsed server and the registered server have different folders.");
		if (now.status().equals("OFF")) helper.order("free");
		else if (!now.status().equals("ON")) throw new Stop("The server is starting or stopping. Wait until it is done, then try again.");

		long size = Files.size(results.resolve("plugin.jar"));
		Path data = plugins.resolve(record.folder);
		if (Files.isDirectory(data))
			try (var files = Files.walk(data)) {
				for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) size += Files.size(file);
			}
		size = size * 3 + Databases.size(config);
		for (Path place : List.of(config.workFolder(), plugins))
			if (Files.getFileStore(place).getUsableSpace() < size + (100 << 20)) throw new Stop("Not enough disk space: " + place);
		return rehearsed;
	}

	private void announce() throws Exception {
		if (times.notice == 0) return;
		helper.order("send", "say " + (times.korean ? times.notice + "초 뒤에 서버를 재시작합니다." : "The server restarts in " + times.notice + " seconds."));
		Thread.sleep(times.notice * 1000L);
	}

	/** A server that hangs before anyone could join has nothing to lose, and would keep the old version from coming back. */
	private void stopBroken() throws Exception {
		boolean neverOn = helper.server().status().equals("STARTING");
		try {
			stopServer(neverOn ? 30 : STOP_SECONDS);
		} catch (Stop e) {
			if (!neverOn) throw e;
			helper.order("kill");
			stopServer(30);
		}
	}

	/** Never by force: that could lose what the players did. */
	private void stopServer(int seconds) throws Exception {
		long end = System.nanoTime() + seconds * 1_000_000_000L;
		while (true) {
			String status = helper.server().status();
			if (status.equals("OFF")) break;
			if (!status.equals("STOPPING")) {
				try {
					helper.order("stop");
				} catch (Stop | IOException e) {
					// It ended just now, or the helper did: the next look tells.
				}
			}
			if (System.nanoTime() > end) throw new Stop("The server did not stop within " + seconds + " seconds. It was not forced; the deploy ended here.");
			Thread.sleep(500);
		}
		helper.order("free");
	}

	private void backUp(Rehearsed rehearsed) throws Exception {
		Path backup = folder.resolve("backup");
		Files.createDirectories(backup);
		if (record.oldJar != null) {
			Files.copy(plugins.resolve(record.oldJar), backup.resolve("plugin.jar"), StandardCopyOption.COPY_ATTRIBUTES);
			if (!Hashes.file(backup.resolve("plugin.jar")).equals(record.oldHash)) throw new Stop("The backup of the JAR differs from the original.");
		}
		Path data = plugins.resolve(record.folder);
		if (Files.isDirectory(data)) {
			String hash = Hashes.folder(data);
			Clone.copy(data, backup.resolve("config"), Set.of());
			if (!Hashes.folder(backup.resolve("config")).equals(hash)) throw new Stop("The backup of the settings differs from the original.");
			record.configHash = hash;
		}
		if (rehearsed.verdict.reasons().stream().anyMatch(reason -> reason.startsWith(Verdict.SCHEMA))) Databases.dump(config, backup.resolve("mysql.sql"));
		record.backedUp = true;
		save();
	}

	private void swap(Path jar) throws IOException {
		put(jar, record.newJar, record.newHash);
		if (record.oldJar != null && !record.oldJar.equals(record.newJar)) Files.delete(plugins.resolve(record.oldJar));
	}

	/** The jar appears whole or not at all. */
	private void put(Path from, String name, String hash) throws IOException {
		Path next = plugins.resolve(".deploy-" + record.id);
		Files.copy(from, next, StandardCopyOption.REPLACE_EXISTING);
		if (!Hashes.file(next).equals(hash)) throw new IOException("The copied JAR differs from the original: " + name);
		Files.move(next, plugins.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	// ---- watching

	/**
	 * Starts the server and looks on for a while.
	 * @param known errors that are nothing new, or null to only report what turns up; @param loads whether the plugin says when it starts
	 */
	private void watch(Set<String> known, boolean loads) throws Exception {
		var plugin = new PluginJar(plugins.resolve(known == null && record.oldJar != null ? record.oldJar : record.newJar), record.plugin, "", false);
		long last = helper.server().startedAt();
		try {
			helper.order("start");
		} catch (IOException e) {
			// The answer got lost; below shows whether it started.
		}
		long limit = System.nanoTime() + times.start * 1_000_000_000L, startedAt = 0, until = 0;
		while (true) {
			var now = helper.server();
			if (startedAt == 0 && now.startedAt() != last) startedAt = now.startedAt();
			boolean ended = now.status().equals("OFF") || startedAt != 0 && now.startedAt() != startedAt;
			boolean on = now.status().equals("ON");
			// First, so that the record shows the error behind whatever else is wrong.
			if (known != null && (ended || on)) judge(known, plugin);
			if (ended)
				throw new Broken(startedAt == 0 ? "The server did not start." : until == 0 ? "The server stopped while it was starting." : "The server stopped after it had started.");
			if (until == 0 && on) {
				until = System.nanoTime() + times.watch * 1_000_000_000L;
				if (!record.reverting) step("Watch");
			}
			if (until != 0) {
				if (loads && !started(helper.console(), record.plugin)) throw new Broken("The plugin " + record.plugin + " did not start or has stopped.");
				if (known != null && !record.problems.isEmpty()) throw new Broken(record.plugin + " caused an error that was not seen before.");
				if (System.nanoTime() > until) return;
			} else if (System.nanoTime() > limit) throw new Broken("The server did not start within " + times.start + " seconds.");
			Thread.sleep(1000);
		}
	}

	private void judge(Set<String> known, PluginJar plugin) throws Exception {
		var fresh = problems(helper.console()).stream().filter(problem -> !known.contains(problem.key())).toList();
		if (fresh.isEmpty()) return;
		// The last entry may have been half written, which makes it look new.
		Thread.sleep(1000);
		var whole = new ArrayList<>(problems(helper.console()));
		whole.removeIf(problem -> known.contains(problem.key()));
		for (var problem : whole) {
			known.add(problem.key());
			(problem.from(plugin) ? record.problems : record.others).add(new Problem(problem.title(), problem.text()));
		}
		save();
	}

	/** Errors of the server's last run and of the rehearsal's two. */
	private Set<String> known(Rehearsed rehearsed) throws IOException {
		var known = new HashSet<String>();
		rehearsed.old.problems.forEach(problem -> known.add(problem.key()));
		rehearsed.next.problems.forEach(problem -> known.add(problem.key()));
		problems(helper.console()).forEach(problem -> known.add(problem.key()));
		return known;
	}

	/** Lets the console tell which errors came only after this deploy. Not worth failing a deploy for. */
	private void remember() {
		try {
			if (Files.exists(server.resolve("logs").resolve("latest.log")) || Files.exists(helper.console()))
				Files.writeString(folder.resolve("seen.json"), GSON.toJson(ConsoleLog.seen(server.resolve("logs"), helper.console())));
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	private static List<ConsoleLog.Problem> problems(Path console) throws IOException {
		if (!Files.exists(console)) return List.of();
		try {
			return ConsoleLog.problems(lines(console));
		} catch (Stop e) {
			return List.of(); // nothing logged yet
		}
	}

	private static List<String> lines(Path console) throws IOException {
		return new String(Files.readAllBytes(console), StandardCharsets.UTF_8).lines().map(line -> line.replaceAll("\u001B\\[[;\\d]*m", "")).toList();
	}

	private static boolean started(Path console, String plugin) throws IOException {
		return Files.exists(console) && started(lines(console), plugin);
	}

	/** Paper says when it turns a plugin on or off; the server's own end turns all of them off. */
	static boolean started(List<String> lines, String plugin) {
		var change = Pattern.compile("^\\[[\\d:]+ INFO]: \\[[^\\]]+] (Enabling|Disabling) " + Pattern.quote(plugin.replace(' ', '_')) + " v.*");
		boolean on = false;
		for (String line : lines) {
			if (line.matches("^\\[[\\d:]+ INFO]: Stopping (the )?server.*")) break;
			var found = change.matcher(line);
			if (found.matches()) on = found.group(1).equals("Enabling");
		}
		return on;
	}

	// ---- back

	/** Automatic, or by hand. Can be started again after it was interrupted. */
	private void revert(boolean loaded) throws Exception {
		record.reverting = true;
		step("Roll back");
		String why = record.message == null ? "" : record.message;
		try {
			stopBroken();
		} catch (Exception e) {
			end(Outcome.FAILED, why + "\nThe server could not be stopped for the rollback, so no file was touched. " + e.getMessage());
			return;
		}
		try {
			restore();
		} catch (Exception e) {
			end(Outcome.FAILED, why + "\nCould not go back to the previous version. " + e.getMessage() + "\nThe backup is on the computer in " + folder.resolve("backup") + "");
			return;
		}
		try {
			watch(null, loaded);
			end(Outcome.REVERTED, why);
		} catch (Exception e) {
			end(Outcome.FAILED, why + "\nThe files are back at the previous version, but the server does not start properly. " + e.getMessage());
		}
	}

	private void restore() throws IOException {
		Path failed = folder.resolve("failed"), data = plugins.resolve(record.folder), saved = failed.resolve(".saved");
		if (!Files.exists(saved)) {
			// Kept, so the cause can be found and data written since can be taken out.
			if (Files.exists(failed)) deleteTree(failed);
			Files.createDirectories(failed);
			if (Files.exists(plugins.resolve(record.newJar))) Files.copy(plugins.resolve(record.newJar), failed.resolve("plugin.jar"));
			if (Files.isDirectory(data)) Clone.copy(data, failed.resolve("config"), Set.of());
			if (Files.exists(helper.console())) Files.copy(helper.console(), failed.resolve("console.log"));
			Files.createFile(saved);
		}
		Path next = plugins.resolve(".deploy-" + record.id + "-config");
		if (Files.exists(next)) deleteTree(next);
		if (record.configHash != null) {
			Clone.copy(folder.resolve("backup").resolve("config"), next, Set.of());
			if (!Hashes.folder(next).equals(record.configHash)) throw new IOException("The backup of the settings has changed.");
		}
		if (Files.isDirectory(data)) deleteTree(data);
		if (record.configHash != null) Files.move(next, data, StandardCopyOption.ATOMIC_MOVE);

		if (record.oldJar != null) put(folder.resolve("backup").resolve("plugin.jar"), record.oldJar, record.oldHash);
		if (!record.newJar.equals(record.oldJar)) Files.deleteIfExists(plugins.resolve(record.newJar));
	}

	private void revertByHand() throws Exception {
		Path file = folder.resolve("deploy.json");
		if (!Files.isRegularFile(file)) throw new Stop("There is no record of the deploy.");
		record = GSON.fromJson(Files.readString(file), Record.class);
		boolean interrupted = record.outcome == null;
		if (!interrupted && record.outcome == Outcome.REVERTED) throw new Stop("This deploy has already been rolled back.");
		if (!record.changed) {
			if (!interrupted) throw new Stop("This deploy did not change the server.");
			giveUp("The deploy was cut off. No file has changed.");
			return;
		}
		if (!record.backedUp) throw new Stop("This deploy has no backup.");
		try (var all = Files.list(folder.getParent())) {
			for (Path other : (Iterable<Path>) all::iterator)
				if (other.getFileName().compareTo(folder.getFileName()) > 0 && Files.exists(other.resolve("deploy.json"))) {
					var later = GSON.fromJson(Files.readString(other.resolve("deploy.json")), Record.class);
					if (later.changed && later.outcome != Outcome.REVERTED) throw new Stop("Only the latest deploy can be rolled back.");
				}
		}
		if (record.outcome == Outcome.DONE && !record.newHash.equals(Hashes.jars(plugins).get(record.newJar)))
			throw new Stop("Not rolled back, because the file of this plugin has changed since the deploy.");
		String status = helper.server().status();
		if (status.equals("ON") && record.outcome == Outcome.DONE) announce();
		record.message = interrupted ? "The deploy was cut off, so the previous version was put back." : record.outcome == Outcome.DONE ? "Rolled back by hand." : record.message;
		record.outcome = null;
		record.startedAt = System.currentTimeMillis();
		Path results = config.workFolder().resolve("results").resolve(record.rehearsal);
		revert(record.oldJar != null && started(results.resolve("old").resolve("console.log"), record.plugin));
	}

	// ---- records

	private void step(String name) throws IOException {
		record.step = name;
		save();
	}

	private void end(Outcome outcome, String message) throws IOException {
		record.outcome = outcome;
		record.message = message == null ? null : message.strip();
		record.endedAt = System.currentTimeMillis();
		save();
	}

	private void save() throws IOException {
		Path next = folder.resolve("deploy.json.new");
		Files.writeString(next, GSON.toJson(record));
		Files.move(next, folder.resolve("deploy.json"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	private void prune() throws IOException {
		List<Path> all;
		try (var folders = Files.list(folder.getParent())) {
			all = folders.filter(Clone::isMarked).sorted().toList();
		}
		for (Path old : all.subList(0, Math.max(0, all.size() - KEEP))) Clone.delete(old);
	}

	/** Only for folders whose content is saved elsewhere. Does not follow links. */
	private static void deleteTree(Path folder) throws IOException {
		List<Path> all;
		try (var files = Files.walk(folder)) {
			all = new ArrayList<>(files.toList());
		}
		for (Path path : all.reversed()) Files.delete(path);
	}
}
