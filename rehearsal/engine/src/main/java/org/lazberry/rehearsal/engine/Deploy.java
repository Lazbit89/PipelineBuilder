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

	/** Seconds. @param notice the players are warned ahead; @param start the server may take; @param watch to look on after that */
	record Times(int notice, int start, int watch) {}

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
			if (lock == null) throw new Stop("이 서버에서 다른 리허설이나 배포가 실행 중입니다.");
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
			step("확인");
			Path results = config.workFolder().resolve("results").resolve(rehearsal);
			Rehearsed rehearsed = check(results);
			var before = helper.server();
			record.wasOn = before.status().equals("ON");
			Set<String> known = known(rehearsed);
			boolean loads = started(results.resolve("new").resolve("console.log"), record.plugin);
			boolean loaded = record.oldJar != null && started(results.resolve("old").resolve("console.log"), record.plugin);
			save();

			if (record.wasOn) {
				step("알림");
				announce();
			}
			step("종료");
			stopServer(STOP_SECONDS);
			step("백업");
			backUp(rehearsed);
			step("교체");
			record.changed = true;
			save();
			try {
				swap(results.resolve("plugin.jar"));
				step("시작");
				watch(known, loads);
			} catch (Exception e) {
				record.message = e instanceof Broken || e instanceof Stop ? e.getMessage() : "배포 도구에 문제가 생겼습니다: " + e;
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
			if (status.equals("STOPPING")) more = "\n서버가 아직 꺼지는 중일 수 있습니다. 콘솔을 확인하세요.";
			else if (status.equals("OFF")) {
				try {
					helper.order("start");
				} catch (Stop | IOException e) {
					more = "\n서버를 다시 켜지 못했습니다. " + e.getMessage();
				}
			}
		}
		end(Outcome.STOPPED, why + more);
	}

	private Rehearsed check(Path results) throws Exception {
		if (!Files.isRegularFile(results.resolve("result.json"))) throw new Stop("리허설 기록이 없습니다.");
		var rehearsed = GSON.fromJson(Files.readString(results.resolve("result.json")), Rehearsed.class);
		record.plugin = rehearsed.plugin;
		record.oldVersion = rehearsed.oldVersion;
		record.newVersion = rehearsed.newVersion;
		var level = rehearsed.verdict.level();
		if (level != Verdict.Level.PASS && level != Verdict.Level.CAUTION) throw new Stop("리허설 판정이 " + level.label + "이라 배포할 수 없습니다.");
		if (rehearsed.sha256 == null || !Files.isRegularFile(results.resolve("plugin.jar"))) throw new Stop("이 리허설은 새 JAR을 보관하지 않았습니다. 다시 리허설하세요.");
		if (!Hashes.file(results.resolve("plugin.jar")).equals(rehearsed.sha256)) throw new Stop("보관한 JAR이 리허설 때와 다릅니다. 다시 리허설하세요.");
		if (!Hashes.jars(plugins).equals(rehearsed.plugins)) throw new Stop("리허설한 뒤에 서버의 플러그인이 바뀌었습니다. 다시 리허설하세요.");
		// The name becomes a folder's name, which gets replaced.
		record.folder = rehearsed.plugin.replace(' ', '_');
		if (!record.folder.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*")) throw new Stop("플러그인 이름에 쓸 수 없는 글자가 있습니다: " + rehearsed.plugin);
		record.newJar = rehearsed.jar;
		record.oldJar = rehearsed.oldJar;
		record.newHash = rehearsed.sha256;
		record.oldHash = record.oldJar == null ? null : rehearsed.plugins.get(record.oldJar);
		if (!record.newJar.equals(record.oldJar) && Files.exists(plugins.resolve(record.newJar)))
			throw new Stop("서버에 이름이 같은 다른 플러그인 파일이 있습니다: " + record.newJar);
		if (Files.isDirectory(plugins.resolve("update")))
			for (PluginJar waiting : PluginJar.in(plugins.resolve("update")))
				if (waiting.name().equals(rehearsed.plugin)) throw new Stop("plugins/update에 같은 플러그인이 있어 켜질 때 바뀝니다. 먼저 치워 주세요: " + waiting.file().getFileName());

		var now = helper.server();
		if (!Path.of(now.folder()).equals(server.toRealPath())) throw new Stop("리허설한 서버와 등록한 서버의 폴더가 다릅니다.");
		if (now.status().equals("OFF")) helper.order("free");
		else if (!now.status().equals("ON")) throw new Stop("서버가 켜지거나 꺼지는 중입니다. 끝난 뒤 다시 하세요.");

		long size = Files.size(results.resolve("plugin.jar"));
		Path data = plugins.resolve(record.folder);
		if (Files.isDirectory(data))
			try (var files = Files.walk(data)) {
				for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) size += Files.size(file);
			}
		size = size * 3 + Databases.size(config);
		for (Path place : List.of(config.workFolder(), plugins))
			if (Files.getFileStore(place).getUsableSpace() < size + (100 << 20)) throw new Stop("디스크 공간이 부족합니다: " + place);
		return rehearsed;
	}

	private void announce() throws Exception {
		if (times.notice == 0) return;
		helper.order("send", "say " + times.notice + "초 뒤에 서버를 재시작합니다.");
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
			if (System.nanoTime() > end) throw new Stop("서버가 " + seconds + "초 안에 꺼지지 않았습니다. 강제로 끄지 않고 멈췄습니다.");
			Thread.sleep(500);
		}
		helper.order("free");
	}

	private void backUp(Rehearsed rehearsed) throws Exception {
		Path backup = folder.resolve("backup");
		Files.createDirectories(backup);
		if (record.oldJar != null) {
			Files.copy(plugins.resolve(record.oldJar), backup.resolve("plugin.jar"), StandardCopyOption.COPY_ATTRIBUTES);
			if (!Hashes.file(backup.resolve("plugin.jar")).equals(record.oldHash)) throw new Stop("백업한 JAR이 원본과 다릅니다.");
		}
		Path data = plugins.resolve(record.folder);
		if (Files.isDirectory(data)) {
			String hash = Hashes.folder(data);
			Clone.copy(data, backup.resolve("config"), Set.of());
			if (!Hashes.folder(backup.resolve("config")).equals(hash)) throw new Stop("백업한 설정이 원본과 다릅니다.");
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
		if (!Hashes.file(next).equals(hash)) throw new IOException("복사한 JAR이 원본과 다릅니다: " + name);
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
				throw new Broken(startedAt == 0 ? "서버가 켜지지 않았습니다." : until == 0 ? "서버가 켜지는 도중에 꺼졌습니다." : "서버가 켜진 뒤에 꺼졌습니다.");
			if (until == 0 && on) {
				until = System.nanoTime() + times.watch * 1_000_000_000L;
				if (!record.reverting) step("지켜보기");
			}
			if (until != 0) {
				if (loads && !started(helper.console(), record.plugin)) throw new Broken(record.plugin + " 플러그인이 켜지지 않았거나 꺼졌습니다.");
				if (known != null && !record.problems.isEmpty()) throw new Broken(record.plugin + "에서 처음 보는 에러가 나왔습니다.");
				if (System.nanoTime() > until) return;
			} else if (System.nanoTime() > limit) throw new Broken("서버가 " + times.start + "초 안에 켜지지 않았습니다.");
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
		step("되돌리기");
		String why = record.message == null ? "" : record.message;
		try {
			stopBroken();
		} catch (Exception e) {
			end(Outcome.FAILED, why + "\n되돌리는 중에 서버를 끄지 못해 파일을 건드리지 않았습니다. " + e.getMessage());
			return;
		}
		try {
			restore();
		} catch (Exception e) {
			end(Outcome.FAILED, why + "\n이전 버전으로 되돌리지 못했습니다. " + e.getMessage() + "\n백업은 서버컴의 " + folder.resolve("backup") + "에 있습니다.");
			return;
		}
		try {
			watch(null, loaded);
			end(Outcome.REVERTED, why);
		} catch (Exception e) {
			end(Outcome.FAILED, why + "\n파일은 이전 버전으로 되돌렸지만 서버가 정상으로 켜지지 않습니다. " + e.getMessage());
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
			if (!Hashes.folder(next).equals(record.configHash)) throw new IOException("백업한 설정이 바뀌었습니다.");
		}
		if (Files.isDirectory(data)) deleteTree(data);
		if (record.configHash != null) Files.move(next, data, StandardCopyOption.ATOMIC_MOVE);

		if (record.oldJar != null) put(folder.resolve("backup").resolve("plugin.jar"), record.oldJar, record.oldHash);
		if (!record.newJar.equals(record.oldJar)) Files.deleteIfExists(plugins.resolve(record.newJar));
	}

	private void revertByHand() throws Exception {
		Path file = folder.resolve("deploy.json");
		if (!Files.isRegularFile(file)) throw new Stop("배포 기록이 없습니다.");
		record = GSON.fromJson(Files.readString(file), Record.class);
		boolean interrupted = record.outcome == null;
		if (!interrupted && record.outcome == Outcome.REVERTED) throw new Stop("이미 되돌린 배포입니다.");
		if (!record.changed) {
			if (!interrupted) throw new Stop("이 배포는 서버를 바꾸지 않았습니다.");
			giveUp("배포가 도중에 멈췄습니다. 바뀐 파일은 없습니다.");
			return;
		}
		if (!record.backedUp) throw new Stop("백업이 없는 배포입니다.");
		try (var all = Files.list(folder.getParent())) {
			for (Path other : (Iterable<Path>) all::iterator)
				if (other.getFileName().compareTo(folder.getFileName()) > 0 && Files.exists(other.resolve("deploy.json"))) {
					var later = GSON.fromJson(Files.readString(other.resolve("deploy.json")), Record.class);
					if (later.changed && later.outcome != Outcome.REVERTED) throw new Stop("가장 최근 배포만 되돌릴 수 있습니다.");
				}
		}
		if (record.outcome == Outcome.DONE && !record.newHash.equals(Hashes.jars(plugins).get(record.newJar)))
			throw new Stop("배포한 뒤에 이 플러그인의 파일이 바뀌어 되돌리지 않았습니다.");
		String status = helper.server().status();
		if (status.equals("ON") && record.outcome == Outcome.DONE) announce();
		record.message = interrupted ? "배포가 도중에 멈춰 이전 버전으로 되돌렸습니다." : record.outcome == Outcome.DONE ? "직접 되돌렸습니다." : record.message;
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
