package org.lazberry.rehearsal.app;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** The rehearsal in progress, and what the server's computer knows about earlier ones. */
final class Session {
	record Past(String id, String level, String version) {}

	/** What the page draws. @param ssh the connected computer, or null; @param target the server that plugins, databases, problem and history are about; @param runs the server of the current or last rehearsal; @param stopped why there is no verdict, or null; @param needsNative the user may agree and go on; @param setup the command that makes the helper start with the server's computer */
	record State(String ssh, String target, int plugins, boolean databases, String problem, List<Past> history,
	             boolean running, String runs, String file, String step, long startedAt, List<String> enabled, List<String> log, String stopped, boolean needsNative, String result, String setup) {}

	private static final int LOG_LINES = 400;
	private static final Pattern ENABLING = Pattern.compile("^\\[[\\d:]+ INFO]: \\[[^\\]]+] Enabling (.+) v\\S+");

	private final Remote remote;
	private final Servers servers;
	private final List<Path> engine;
	private final Path file;
	private final Connect connect = new Connect(Path.of(System.getProperty("user.home"), ".ssh"));

	/** How the helper says to rehearse a server. @param config and work are on its computer; @param problem why it cannot be done, or null */
	private record Plan(String config, String work, int plugins, boolean databases, String problem) {}

	private String target, problem;
	private Plan plan;
	private List<Past> history = List.of();

	private boolean running, needsNative, cancelled;
	private String runs, jarName, step, stopped, result, pid;
	private Plan used;
	private long startedAt;
	private final ArrayDeque<String> log = new ArrayDeque<>();
	private final List<String> enabled = new ArrayList<>();
	private Process tail;

	/** @param engine the engine's jars, engine.jar first; @param file remembers the connected computer */
	Session(Remote remote, Servers servers, List<Path> engine, Path file) {
		this.remote = remote;
		this.servers = servers;
		this.engine = engine;
		this.file = file;
	}

	/** Moves on to another computer once everything needed is there. */
	Connect.Answer connect(String ssh, boolean trust) throws Exception {
		Settings old = remote.settings();
		var next = new Settings(ssh, old != null && old.ssh().equals(ssh) ? old.folder() : "rehearsal");
		synchronized (this) {
			if (running) throw new IOException("리허설이 끝난 뒤에 바꿀 수 있습니다.");
		}
		var answer = connect.attempt(next, trust);
		if (!answer.need().equals("NOTHING")) return answer;
		next.write(file);
		remote.use(next);
		servers.disconnect();
		synchronized (this) {
			target = problem = runs = stopped = result = null;
			plan = null;
			history = List.of();
		}
		return answer;
	}

	synchronized State state() {
		return new State(remote.settings() == null ? null : remote.settings().ssh(), target, plan == null ? 0 : plan.plugins, plan != null && plan.databases, problem, history,
				running, runs, jarName, step, startedAt, List.copyOf(enabled), List.copyOf(log), stopped, needsNative, result, remote.setup());
	}

	/** Learns how to rehearse this server and what came of it before. */
	void select(String id) {
		Plan next = null;
		var past = new ArrayList<Past>();
		String wrong;
		try {
			var request = new JsonObject();
			request.addProperty("op", "rehearsal");
			request.addProperty("id", id);
			next = new Gson().fromJson(servers.ask(request.toString()), Plan.class);
			wrong = next.problem;
			if (wrong == null) remote.output("""
					ls -r %1$s/results 2>/dev/null | head -30 | while read -r id; do
					  f=%1$s/results/$id/result.json; [ -f "$f" ] || continue
					  echo "$id $(sed -nE 's/^    "level": "([A-Z]+)",?$/\\1/p' "$f" | head -1) $(sed -nE 's/^  "newVersion": "(.*)",?$/\\1/p' "$f" | head -1)"
					done""".formatted(quote(next.work))).lines().map(line -> line.split(" ", 3)).filter(parts -> parts.length == 3 && isId(parts[0]))
					.forEach(parts -> past.add(new Past(parts[0], parts[1], parts[2])));
		} catch (Exception e) {
			wrong = e.getMessage();
		}
		synchronized (this) {
			target = id;
			plan = next;
			history = past;
			problem = wrong;
		}
	}

	/** @return result.json as the engine wrote it */
	String result(String id) throws Exception {
		if (!isId(id)) throw new IOException("없는 기록입니다.");
		String work;
		synchronized (this) {
			if (plan == null || plan.work == null) throw new IOException("없는 기록입니다.");
			work = plan.work;
		}
		return remote.output("cat " + quote(work) + "/results/" + id + "/result.json");
	}

	private static boolean isId(String id) { return id.matches("\\d{8}-\\d{6}-\\d{3}"); }

	/** Has the helper put a rehearsed jar on the server, or take a deploy back. It goes on without us. @param op deploy or revert */
	void deploy(String op, String server, String what) throws Exception {
		var request = new JsonObject();
		request.addProperty("op", op);
		request.addProperty("id", server);
		request.addProperty("what", what);
		request.addProperty("engine", remote.install("engine", engine));
		servers.ask(request.toString());
	}

	/** @param jar a temporary file, deleted when done; @return false when a rehearsal is already running */
	boolean start(Path jar, String name, boolean quick, boolean allowNative) throws IOException {
		synchronized (this) {
			if (running) return false;
			if (plan == null || problem != null) throw new IOException(problem == null ? "서버를 먼저 고르세요." : problem);
			used = plan;
			runs = target;
			running = true;
			needsNative = cancelled = false;
			jarName = name;
			step = "올리기";
			stopped = result = pid = null;
			startedAt = System.currentTimeMillis();
			log.clear();
			enabled.clear();
		}
		Thread.ofVirtual().start(() -> {
			String failure = null;
			try {
				failure = rehearse(jar, name, quick, allowNative);
			} catch (Exception e) {
				failure = e.getMessage();
			}
			try {
				Files.deleteIfExists(jar);
			} catch (IOException e) {
				// The system's temp folder is cleaned anyway.
			}
			endTail();
			String about;
			synchronized (this) { about = target; }
			if (about != null) select(about);
			synchronized (this) {
				if (cancelled) stopped = "중단했습니다. 남은 복제본은 다음 리허설을 시작할 때 지워집니다.";
				else if (result == null && stopped == null) stopped = failure;
				running = false;
			}
		});
		return true;
	}

	private String rehearse(Path jar, String name, boolean quick, boolean allowNative) throws Exception {
		String lib = remote.install("engine", engine);
		// Two uploads of the same name must not meet.
		String upload = "uploads/" + UUID.randomUUID();
		remote.output("umask 077; mkdir -p " + upload);
		remote.upload(jar, upload + "/" + safe(name));

		int code = remote.run("""
				umask 077
				[ %s = config.json ] && [ -f env.sh ] && . ./env.sh
				java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "%s/*" org.lazberry.rehearsal.engine.Main --config %s --plugin %s/%s --helper helper --server %s %s </dev/null 2>&1 &
				echo "pid $!"
				wait $!; code=$?
				rm -rf %s
				exit $code""".formatted(quote(used.config), lib, quote(used.config), upload, safe(name), quote(runs), (quick ? "--quick " : "") + (allowNative ? "--allow-native" : ""), upload), this::line);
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
			Process process = remote.start("exec tail -n +1 --pid=" + engine + " -F \"$(ls -d " + quote(used.work) + "/results/*/ | tail -1)" + version + "/console.log\" 2>/dev/null");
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
