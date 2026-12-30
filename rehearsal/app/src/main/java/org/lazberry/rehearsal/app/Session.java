package org.lazberry.rehearsal.app;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** The rehearsal in progress, and what the server's computer knows about earlier ones. */
final class Session {
	record Past(String id, String level, String version) {}

	/** What the page draws. @param stopped why there is no verdict, or null; @param needsNative the user may agree and go on */
	record State(String name, String server, int plugins, boolean databases, String problem, List<Past> history,
	             boolean running, String file, String step, long startedAt, List<String> enabled, List<String> log, String stopped, boolean needsNative, String result) {}

	private static final int LOG_LINES = 400;
	private static final Pattern ENABLING = Pattern.compile("^\\[[\\d:]+ INFO]: \\[[^\\]]+] Enabling (.+) v\\S+");

	private final Settings settings;
	private final Remote remote;
	private final List<Path> engine;

	private String server = "", problem;
	private int plugins;
	private boolean databases;
	private List<Past> history = List.of();

	private boolean running, needsNative, cancelled;
	private String file, step, stopped, result, pid;
	private long startedAt;
	private final ArrayDeque<String> log = new ArrayDeque<>();
	private final List<String> enabled = new ArrayList<>();
	private Process tail;

	/** @param engine the engine's jars, engine.jar first */
	Session(Settings settings, List<Path> engine) {
		this.settings = settings;
		this.remote = new Remote(settings);
		this.engine = engine;
	}

	synchronized State state() {
		return new State(settings.name(), server, plugins, databases, problem, history,
				running, file, step, startedAt, List.copyOf(enabled), List.copyOf(log), stopped, needsNative, result);
	}

	void refresh() {
		try {
			var config = JsonParser.parseString(remote.output("cat config.json")).getAsJsonObject();
			String folder = config.get("server").getAsString();
			int count = Integer.parseInt(remote.output("ls -- " + quote(folder) + "/plugins/*.jar | wc -l").strip());
			var past = new ArrayList<Past>();
			remote.output("""
					ls -r work/results 2>/dev/null | head -30 | while read -r id; do
					  f=work/results/$id/result.json; [ -f "$f" ] || continue
					  echo "$id $(sed -nE 's/^    "level": "([A-Z]+)",?$/\\1/p' "$f" | head -1) $(sed -nE 's/^  "newVersion": "(.*)",?$/\\1/p' "$f" | head -1)"
					done""").lines().map(line -> line.split(" ", 3)).filter(parts -> parts.length == 3 && isId(parts[0]))
					.forEach(parts -> past.add(new Past(parts[0], parts[1], parts[2])));
			synchronized (this) {
				server = folder;
				plugins = count;
				databases = config.has("mysql") || config.has("redis");
				history = past;
				problem = null;
			}
		} catch (Exception e) {
			synchronized (this) {
				problem = e instanceof IOException ? e.getMessage() : "서버컴의 config.json을 읽을 수 없습니다: " + e.getMessage();
			}
		}
	}

	/** @return result.json as the engine wrote it */
	String result(String id) throws Exception {
		if (!isId(id)) throw new IOException("없는 기록입니다.");
		return remote.output("cat work/results/" + id + "/result.json");
	}

	private static boolean isId(String id) { return id.matches("\\d{8}-\\d{6}-\\d{3}"); }

	/** @param jar a temporary file, deleted when done; @return false when a rehearsal is already running */
	boolean start(Path jar, String name, boolean allowNative) {
		synchronized (this) {
			if (running) return false;
			running = true;
			needsNative = cancelled = false;
			file = name;
			step = "올리기";
			stopped = result = pid = null;
			startedAt = System.currentTimeMillis();
			log.clear();
			enabled.clear();
		}
		Thread.ofVirtual().start(() -> {
			String failure = null;
			try {
				failure = rehearse(jar, name, allowNative);
			} catch (Exception e) {
				failure = e.getMessage();
			}
			try {
				Files.deleteIfExists(jar);
			} catch (IOException e) {
				// The system's temp folder is cleaned anyway.
			}
			endTail();
			refresh();
			synchronized (this) {
				if (cancelled) stopped = "중단했습니다. 남은 복제본은 다음 리허설을 시작할 때 지워집니다.";
				else if (result == null && stopped == null) stopped = failure;
				running = false;
			}
		});
		return true;
	}

	private String rehearse(Path jar, String name, boolean allowNative) throws Exception {
		// Named after its contents, so a rehearsal that is still running keeps the jars it started with.
		// shortcut: old engines stay on the server, a few MB each; clean up when versions are released.
		String lib = "engine-" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(engine.getFirst()))).substring(0, 16);
		if (remote.run("test -f " + lib + "/ready", line -> {}) != 0) {
			remote.output("umask 077; mkdir -p " + lib);
			for (Path file : engine) remote.upload(file, lib + "/" + file.getFileName());
			remote.output("touch " + lib + "/ready");
		}
		// Two uploads of the same name must not meet.
		String upload = "uploads/" + UUID.randomUUID();
		remote.output("umask 077; mkdir -p " + upload);
		remote.upload(jar, upload + "/" + safe(name));

		int code = remote.run("""
				umask 077
				[ -f env.sh ] && . ./env.sh
				java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "%s/*" org.lazberry.rehearsal.engine.Main --config config.json --plugin %s/%s %s </dev/null 2>&1 &
				echo "pid $!"
				wait $!; code=$?
				rm -rf %s
				exit $code""".formatted(lib, upload, safe(name), allowNative ? "--allow-native" : "", upload), this::line);
		if (code == 255) return "서버컴과 연결이 끊겼습니다. 리허설은 서버컴에서 계속되고, 끝나면 최근 리허설에 나타납니다.";
		return "리허설이 결과 없이 끝났습니다 (" + code + ").";
	}

	/** One line the engine printed. */
	void line(String line) {
		String console = null;
		synchronized (this) {
			if (line.startsWith("pid ") && pid == null) {
				pid = line.substring(4);
			} else if (line.startsWith("· ")) {
				step = line.substring(2);
				if (step.equals("기존 버전 실행")) console = "old";
				if (step.equals("새 버전 실행")) console = "new";
				log.clear();
				enabled.clear();
			} else if (line.startsWith("자세한 결과: ")) {
				String id = line.substring(line.lastIndexOf('/') + 1);
				if (isId(id)) result = id;
			} else if (line.startsWith("중단: ")) {
				stopped = line.substring(4);
			} else if (stopped != null) {
				// The rest of a refusal; the only one the user can wave through names the option.
				needsNative |= line.contains("--allow-native");
				stopped += "\n" + line.replace("괜찮다면 --allow-native를 붙여 다시 실행하세요.", "").strip();
			}
		}
		endTail();
		if (console != null) follow(console);
	}

	/** Shows the clone's console. It ends with the engine, so nothing stays behind on the server. */
	private void follow(String version) {
		String engine;
		synchronized (this) { engine = pid; }
		if (engine == null || !engine.matches("\\d+")) return;
		try {
			Process process = remote.start("exec tail -n +1 --pid=" + engine + " -F \"$(ls -d work/results/*/ | tail -1)" + version + "/console.log\" 2>/dev/null");
			synchronized (this) { tail = process; }
			Thread.ofVirtual().start(() -> {
				try {
					Remote.read(process, line -> {
						synchronized (this) {
							if (tail != process) return;
							console(line);
						}
					});
				} catch (IOException e) {
					// Only the live view is lost; the log is in the results.
				}
			});
		} catch (IOException e) {
			// Same.
		}
	}

	synchronized void console(String raw) {
		String line = raw.replaceAll("\u001B\\[[;\\d]*m", "");
		log.add(line);
		if (log.size() > LOG_LINES) log.removeFirst();
		var plugin = ENABLING.matcher(line);
		if (plugin.find() && !enabled.contains(plugin.group(1))) enabled.add(plugin.group(1));
	}

	private void endTail() {
		Process old;
		synchronized (this) {
			old = tail;
			tail = null;
		}
		if (old != null) old.destroy();
	}

	void cancel() throws Exception {
		String engine;
		synchronized (this) {
			if (!running || pid == null || !pid.matches("\\d+")) throw new IOException("아직 중단할 수 없습니다. 잠시 뒤 다시 누르세요.");
			engine = pid;
		}
		remote.output("kill " + engine);
		synchronized (this) { cancelled = true; }
	}

	static String safe(String name) {
		String safe = name.replaceAll("[^A-Za-z0-9._+-]", "_").replaceAll("^[.-]+", "_");
		return safe.endsWith(".jar") ? safe : safe + ".jar";
	}

	private static String quote(String text) { return "'" + text.replace("'", "'\\''") + "'"; }
}
