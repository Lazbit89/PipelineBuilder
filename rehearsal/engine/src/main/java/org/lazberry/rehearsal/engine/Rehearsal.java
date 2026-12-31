package org.lazberry.rehearsal.engine;

import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Copies the server, runs the old and the new version one after the other, and compares them. */
public final class Rehearsal {
	/** @param folder where result.json and the logs are */
	record Result(Verdict verdict, Path folder) {}

	/** @param helper knows whether the server is running; null if there is none, and then it has to be off */
	static Result run(Config config, Path plugin, boolean allowNatives, HelperLink helper, Consumer<String> progress) throws Exception {
		Files.createDirectories(config.workFolder());
		try (var channel = FileChannel.open(config.workFolder().resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
		     var lock = channel.tryLock()) {
			if (lock == null) throw new Stop("이 작업 폴더에서 다른 리허설이나 배포가 실행 중입니다.");
			cleanUpAfterCrash(config.workFolder());
			return runLocked(config, plugin, allowNatives, helper, progress);
		}
	}

	private static Result runLocked(Config config, Path file, boolean allowNatives, HelperLink helper, Consumer<String> progress) throws Exception {
		progress.accept("사전 점검");
		if (!Files.isRegularFile(file)) throw new Stop("새 플러그인 파일이 없습니다: " + file);
		PluginJar candidate = PluginJar.read(file);
		if (candidate == null) throw new Stop("플러그인이 아닙니다: " + file.getFileName());
		var plugins = PluginJar.in(config.serverFolder().resolve("plugins"));
		var original = helper == null ? null : helper.server();
		if (original != null && !Path.of(original.folder()).equals(config.serverFolder().toRealPath())) throw new Stop("설정한 서버와 등록한 서버의 폴더가 다릅니다.");
		if (original != null && !List.of("ON", "OFF").contains(original.status())) throw new Stop("서버가 켜지거나 꺼지는 중입니다. 끝난 뒤 다시 하세요.");
		boolean running = original != null && original.status().equals("ON");
		Preflight.check(config, plugins, candidate, allowNatives, running);
		PluginJar replaced = plugins.stream().filter(plugin -> plugin.name().equals(candidate.name())).findFirst().orElse(null);

		String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
		Path run = Clone.createMarked(config.workFolder().resolve("run-" + stamp));
		Path results = config.workFolder().resolve("results").resolve(stamp);
		Files.createDirectories(results);
		// What a deploy compares the server with, and the one file it may put there.
		var jars = Hashes.jars(config.serverFolder().resolve("plugins"));
		String hash = Hashes.file(file);
		try {
			Path guard = unpack("guard.jar", run);
			progress.accept("연결 차단 시험");
			try (var check = new LeakCheck(run)) {
				check.verify(config, guard);
			}

			progress.accept("서버 복제");
			Path base = run.resolve("base");
			var databases = new Databases(config, run);
			try (var live = running ? new Live(helper, original) : null) {
				if (live != null) live.pause();
				Clone.copy(config.serverFolder(), base, Set.of("logs"));
				if (config.mysql() != null || config.redis() != null) {
					progress.accept("DB 복제");
					databases.copyOriginals();
				}
				if (live != null) live.check();
			}
			Clone.isolate(base);
			Files.createDirectories(base.resolve("plugins"));
			Files.copy(unpack("probe.jar", run), base.resolve("plugins").resolve("rehearsal-probe.jar"));

			progress.accept("기존 버전 실행");
			Run before = runVersion(config, run, base, results.resolve("old"), guard, databases, null, null);
			Verdict verdict;
			Run after = null;
			if (before.failure() != null) {
				verdict = Verdict.of(before, before, replaced, candidate, config.measure());
			} else {
				progress.accept("새 버전 실행");
				after = runVersion(config, run, base, results.resolve("new"), guard, databases, replaced, candidate);
				verdict = Verdict.of(before, after, replaced, candidate, config.measure());
			}
			if (running) verdict.unchecked().add("서버가 켜진 채로 측정했습니다. 두 버전을 재는 동안 실제 서버의 접속자가 달라지면 수치도 달라질 수 있습니다.");
			var json = new java.util.LinkedHashMap<String, Object>(Map.of("plugin", candidate.name(), "newVersion", candidate.version(),
					"oldVersion", replaced == null ? "" : replaced.version(), "verdict", verdict, "old", before));
			if (after != null) json.put("new", after);
			if (verdict.level() == Verdict.Level.PASS || verdict.level() == Verdict.Level.CAUTION) {
				// shortcut: these copies are never removed; clean up old results when they are given an age limit.
				Files.copy(file, results.resolve("plugin.jar"));
				json.put("jar", file.getFileName().toString());
				json.put("sha256", hash);
				json.put("plugins", jars);
				if (replaced != null) json.put("oldJar", replaced.file().getFileName().toString());
			}
			Files.writeString(results.resolve("result.json"), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json));
			return new Result(verdict, results);
		} finally {
			progress.accept("복제본 정리");
			deleteWithRetry(run);
		}
	}

	private static Run runVersion(Config config, Path run, Path base, Path results, Path guard, Databases databases, PluginJar remove, PluginJar add) throws Exception {
		Path server = Clone.createMarked(run.resolve("server"));
		Clone.copy(base, server, Set.of());
		Path plugins = server.resolve("plugins");
		if (remove != null) Files.delete(plugins.resolve(remove.file().getFileName()));
		if (add != null) Files.copy(add.file(), plugins.resolve(add.file().getFileName()));
		Run result = Run.start(config, server, results, guard, run.resolve("server.pid"), databases);
		deleteWithRetry(server);
		return result;
	}

	/** An empty folder, whatever the last run left in it. */
	static Path fresh(Path folder) throws Exception {
		if (Files.exists(folder)) deleteWithRetry(folder);
		return Clone.createMarked(folder);
	}

	private static Path unpack(String name, Path folder) throws IOException {
		Path file = folder.resolve(name);
		try (var in = Rehearsal.class.getResourceAsStream("/" + name)) {
			Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
		}
		return file;
	}

	/** Windows keeps files open for a moment after a process ends. */
	private static void deleteWithRetry(Path folder) throws Exception {
		for (int attempt = 0; ; attempt++) {
			try {
				Clone.delete(folder);
				return;
			} catch (IOException e) {
				if (attempt == 20) throw e;
				Thread.sleep(250);
			}
		}
	}

	/** An engine that was killed leaves a server and a copy with the users' data behind. */
	private static void cleanUpAfterCrash(Path work) throws Exception {
		try (var folders = Files.newDirectoryStream(work, "run-*")) {
			for (Path folder : folders) {
				if (!Clone.isMarked(folder)) continue;
				try (var pidFiles = Files.newDirectoryStream(folder, "*.pid")) {
					for (Path pidFile : pidFiles) Child.endLeftover(pidFile);
				}
				deleteWithRetry(folder);
			}
		}
	}

	private Rehearsal() {}
}
