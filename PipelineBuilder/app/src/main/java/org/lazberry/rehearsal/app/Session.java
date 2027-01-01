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

	/** What the page draws. @param motion null until the user has chosen; @param ssh the connected computer, or null; @param target the server that plugins, databases, problem and history are about; @param runs the server of the current or last rehearsal; @param stopped why there is no verdict, or null; @param needsNative the user may agree and go on; @param setup the command that makes the helper start with the server's computer */
	record State(String language, Boolean motion, List<Settings> computers, String ssh, String target, int plugins, boolean databases, String problem, List<Past> history,
	             boolean running, String runs, String file, String step, long startedAt, List<String> enabled, List<String> log, String stopped, boolean needsNative, String result, String setup) {}

	private static final int LOG_LINES = 400;
	private static final Pattern ENABLING = Pattern.compile("^\\[[\\d:]+ INFO]: \\[[^\\]]+] Enabling (.+) v\\S+");

	private final Remote remote;
	private final Servers servers;
	private final List<Path> engine;
	private final Computers computers;
	private final Connect connect = new Connect(Path.of(System.getProperty("user.home"), ".ssh"));

	/** How the helper says to rehearse a server. @param config and work are on its computer; @param problem why it cannot be done, or null */
	record Plan(String config, String work, int plugins, boolean databases, String problem) {}

	/** What is known about rehearsing a server. @param problem why it cannot be done, or null */
	record About(String server, Plan plan, List<Past> history, String problem) {}

	private static final About NONE = new About(null, null, List.of(), null);

	private About about = NONE;

	private boolean running, needsNative, cancelled;
	private String runs, jarName, step, stopped, result, pid;
	private Plan used;
	private long startedAt;
	private final ArrayDeque<String> log = new ArrayDeque<>();
	private final List<String> enabled = new ArrayList<>();
	private Process tail;

	/** @param engine the engine's jars, engine.jar first; @param computers remembers the connected ones */
	Session(Remote remote, Servers servers, List<Path> engine, Computers computers) {
		this.remote = remote;
		this.servers = servers;
		this.engine = engine;
		this.computers = computers;
	}

	/** Moves on to another computer once everything needed is there. @param name for the list; empty keeps the one it has; @param key null keeps the one it has; @param password used once, may be null */
	Connect.Answer connect(String ssh, String name, String key, String password, boolean trust) throws Exception {
		Settings old = computers.find(ssh);
		var next = new Settings((name == null || name.isBlank()) && old != null ? old.name() : name, ssh, old != null ? old.folder() : "rehearsal", key == null && old != null ? old.key() : key);
		synchronized (this) { idle(); }
		var answer = connect.attempt(next, trust, password == null ? "" : password);
		if (!answer.need().equals("NOTHING")) return answer;
		synchronized (this) {
			idle(); // one may have been started meanwhile
			computers.use(next);
			move(next);
		}
		servers.disconnect();
		return answer;
	}

	/** Takes a computer off the list. Nothing changes on it. */
	void forget(String ssh) throws IOException {
		synchronized (this) {
			boolean used = remote.settings() != null && remote.settings().ssh().equals(ssh);
			if (used) idle();
			computers.remove(ssh);
			if (!used) return;
			move(null);
		}
		servers.disconnect();
	}

	private void idle() throws IOException {
		if (running) throw new IOException("You can switch when the rehearsal is done.");
	}

	private void move(Settings next) {
		remote.use(next);
		runs = stopped = result = null;
		about = NONE;
	}

	synchronized State state() {
		return new State(computers.language(), computers.motion(), computers.all(), remote.settings() == null ? null : remote.settings().ssh(), about.server, about.plan == null ? 0 : about.plan.plugins, about.plan != null && about.plan.databases, about.problem, about.history,
				running, runs, jarName, step, startedAt, List.copyOf(enabled), List.copyOf(log), stopped, needsNative, result, remote.setup());
	}

	/** Learns how to rehearse this server and what came of it before. */
	void select(String id) {
		Settings asked = remote.settings();
		var next = look(id);
		synchronized (this) {
			if (remote.settings() == asked) about = next; // else the user has moved on to another computer
		}
	}

	About look(String id) {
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
		return new About(id, next, past, wrong);
	}

	/** @return result.json as the engine wrote it */
	String result(String id) throws Exception {
		About of;
		synchronized (this) { of = about; }
		return result(of, id);
	}

	String result(About of, String id) throws Exception {
		if (!isId(id) || of.plan == null || of.plan.work == null) throw new IOException("There is no such record.");
		return remote.output("cat " + quote(of.plan.work) + "/results/" + id + "/result.json");
	}

	private static boolean isId(String id) { return id.matches("\\d{8}-\\d{6}-\\d{3}"); }

	/** Has the helper put a rehearsed jar on the server, or take a deploy back. It goes on without us. @param op deploy or revert */
	void deploy(String op, String server, String what) throws Exception {
		var request = new JsonObject();
		request.addProperty("op", op);
		request.addProperty("id", server);
		request.addProperty("what", what);
		request.addProperty("language", computers.language());
		request.addProperty("engine", remote.install("engine", engine));
		servers.ask(request.toString());
	}

	/** @param jar a temporary file, deleted when done; @return false when a rehearsal is already running */
	boolean start(Path jar, String name, boolean quick, boolean allowNative) throws IOException {
		About on;
		synchronized (this) { on = about; }
		return start(on, jar, name, quick, allowNative);
	}

	boolean start(About on, Path jar, String name, boolean quick, boolean allowNative) throws IOException {
		synchronized (this) {
			if (running) return false;
			if (on.plan == null || on.problem != null) throw new IOException(on.problem == null ? "Choose a server first." : on.problem);
			used = on.plan;
			runs = on.server;
			running = true;
			needsNative = cancelled = false;
			jarName = name;
			step = "Upload";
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
			String shown;
			synchronized (this) { shown = about.server; }
			if (shown != null) select(shown);
			synchronized (this) {
				if (cancelled) stopped = "Cancelled. What is left of the clone is deleted when the next rehearsal starts.";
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
		if (code == 255) return "The connection to the computer was lost. The rehearsal goes on there and shows up under recent rehearsals when it is done.";
		return "The rehearsal ended without a result (" + code + ").";
	}

	/** One line the engine printed. */
	void line(String line) {
		String console = null;
		synchronized (this) {
			if (line.startsWith("pid ") && pid == null) {
				pid = line.substring(4);
			} else if (line.startsWith("· ")) {
				step = line.substring(2);
				if (step.equals("Run old version")) console = "old";
				if (step.equals("Run new version")) console = "new";
				log.clear();
				enabled.clear();
			} else if (line.startsWith("Details: ")) {
				String id = line.substring(line.lastIndexOf('/') + 1);
				if (isId(id)) result = id;
			} else if (line.startsWith("Stopped: ")) {
				stopped = line.substring("Stopped: ".length());
			} else if (stopped != null) {
				// The rest of a refusal; the only one the user can wave through names the option.
				needsNative |= line.contains("--allow-native");
				stopped += "\n" + line.replace("If that is fine, run again with --allow-native.", "").strip();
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
			if (!running || pid == null || !pid.matches("\\d+")) throw new IOException("It cannot be cancelled yet. Try again in a moment.");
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
