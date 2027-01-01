package org.lazberry.rehearsal.app;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** One run of a project's own Gradle. It makes the JARs and leaves the tests out. */
final class Build {
	/** @param line and column count from 1, column 0 when unknown; @param code the lines around it; @param first the number of the first of them */
	record Problem(String file, int line, int column, boolean error, String message, List<String> code, int first) {}

	/** @param platform paper, or velocity, whose plugins cannot be rehearsed yet */
	record Jar(String file, String plugin, String version, String platform, long bytes, long changed) {}

	/** @param state RUNNING, DONE, FAILED or CANCELLED; @param total 0 until Gradle knows its tasks; @param why what Gradle says went wrong, or null; @param log from the asked line on; @param next what to ask for then; @param cut lines before the log that are no longer kept */
	record View(String state, long startedAt, long endedAt, int java, int done, int total, String task, String why, List<Problem> problems, List<Jar> jars, List<String> log, int next, boolean cut) {}

	private static final int LOG_LINES = 5000;
	private static final String MARK = "##rehearsal ";
	/** Gradle itself says which tasks will run and which JARs they make, so nothing has to be guessed from files left by earlier builds. */
	private static final String SCRIPT = """
			gradle.taskGraph.whenReady { graph ->
				println '##rehearsal tasks ' + graph.allTasks.size()
				graph.allTasks.each { task ->
					def type = task.getClass().name
					if (type.contains('RemapJar') && task.hasProperty('outputJar')) println '##rehearsal jar 2 ' + task.outputJar.get().asFile
					else if (task instanceof org.gradle.api.tasks.bundling.Jar) println '##rehearsal jar ' + (type.toLowerCase().contains('shadow') ? 1 : 0) + ' ' + (task.hasProperty('archiveFile') ? task.archiveFile.get().asFile : task.archivePath)
				}
			}
			""";
	private static final Pattern TASK = Pattern.compile("^> Task (:\\S+)(?: (.*))?$"),
			JAVAC = Pattern.compile("^\\s*(.+\\.java):(\\d+): (error|warning|오류|경고): (.*)$"),
			KOTLIN = Pattern.compile("^([ew]): (?:file:///)?(.+\\.kts?):(?: ?\\()?(\\d+)[:,] ?(\\d+)\\)?:? (.*)$"),
			WHERE = Pattern.compile("^(?:Build|Settings|Script) file '(.+)' line: (\\d+)$"),
			NAME = Pattern.compile("(?m)^name:\\s*[\"']?([^\"'#\\r\\n]+?)[\"']?\\s*(?:#.*)?$"), VERSION = Pattern.compile("(?m)^version:\\s*[\"']?([^\"'#\\r\\n]+?)[\"']?\\s*(?:#.*)?$"),
			ID = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\""), JSON_VERSION = Pattern.compile("\"version\"\\s*:\\s*\"([^\"]+)\"");

	private final Path folder;
	private final Projects.Java java;
	private final Process process;
	private final long startedAt = System.currentTimeMillis();
	private final List<String> log = new ArrayList<>();
	private final Map<String, Integer> made = new LinkedHashMap<>();
	private final Set<String> tasks = new HashSet<>();
	private int dropped, total;
	private long endedAt;
	private String state = "RUNNING", task = "", why;
	private List<Problem> problems = List.of();
	private List<Jar> jars = List.of();

	/** @param scratch a folder of ours for the script that Gradle loads */
	Build(Path folder, Path scratch) throws IOException {
		this.folder = folder;
		var project = Projects.read(folder);
		if (project.gradle().isEmpty()) throw new IOException("This project has no Gradle wrapper. Run \"gradle wrapper\" in its folder once, then build again.");
		java = Projects.fitting(project.gradle(), Projects.installed());
		if (java == null) throw new IOException("No Java on this computer can run Gradle " + project.gradle() + ". Install a JDK up to version " + Projects.newestJava(project.gradle()) + ".");
		Files.createDirectories(scratch);
		Path script = scratch.resolve("build.init.gradle");
		Files.writeString(script, SCRIPT);
		// The wrapper as gradlew.bat starts it, but without a shell in between that would read the folder's name or outlive a cancel.
		var builder = new ProcessBuilder(java.home().resolve("bin").resolve("java").toString(), "-Xmx64m", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8",
				"-Dorg.gradle.appname=gradlew", "-classpath", Projects.wrapper(folder).toString(), "org.gradle.wrapper.GradleWrapperMain",
				// The script above does not run when Gradle takes its plan from that cache.
				"-Dorg.gradle.configuration-cache=false", "-Dorg.gradle.unsafe.configuration-cache=false",
				// Gradle stays in memory for three hours otherwise.
				"-Dorg.gradle.daemon.idletimeout=900000",
				"--console=plain", "--init-script", script.toString(), "assemble");
		// Java 24 and newer complain about Gradle itself otherwise.
		if (java.version() >= 24) builder.command().add(1, "--enable-native-access=ALL-UNNAMED");
		builder.directory(folder.toFile()).redirectErrorStream(true).environment().put("JAVA_HOME", java.home().toString());
		process = builder.start();
		process.getOutputStream().close();
		Thread.ofVirtual().start(this::follow);
	}

	synchronized boolean running() { return state.equals("RUNNING"); }

	/** Gradle stops the work when the one who asked for it is gone. */
	synchronized void cancel() {
		if (!running()) return;
		state = "CANCELLED";
		process.destroy();
	}

	synchronized View view(int from) {
		int start = Math.max(0, Math.min(from - dropped, log.size()));
		return new View(state, startedAt, endedAt, java.version(), tasks.size(), total, task, why, problems, jars, List.copyOf(log.subList(start, log.size())), dropped + log.size(), from < dropped);
	}

	/** @return the JAR, as long as it is still the one this build made */
	synchronized Path jar(int index) throws IOException {
		if (index < 0 || index >= jars.size()) throw new IOException("There is no such record.");
		var jar = jars.get(index);
		File file = new File(jar.file);
		if (file.length() != jar.bytes || file.lastModified() != jar.changed) throw new IOException("The JAR has changed since this build. Build again.");
		return file.toPath();
	}

	private void follow() {
		int code = -1;
		try (BufferedReader out = process.inputReader(StandardCharsets.UTF_8)) {
			for (String line; (line = out.readLine()) != null; ) line(line);
			code = process.waitFor();
		} catch (IOException | InterruptedException e) {
			line(e.toString());
		}
		List<String> all;
		synchronized (this) { all = List.copyOf(log); }
		var found = problems(all);
		var plugins = code == 0 ? plugins() : List.<Jar>of();
		synchronized (this) {
			problems = found;
			jars = plugins;
			why = code == 0 ? null : why(all);
			if (running()) state = code == 0 ? "DONE" : "FAILED";
			endedAt = System.currentTimeMillis();
		}
	}

	private synchronized void line(String line) {
		if (line.startsWith(MARK)) {
			String[] parts = line.substring(MARK.length()).split(" ", 3);
			if (parts[0].equals("tasks")) total += Integer.parseInt(parts[1]); // once for every included build
			else if (parts.length == 3) made.put(parts[2], Integer.parseInt(parts[1]));
			return;
		}
		var started = TASK.matcher(line);
		if (started.matches()) {
			task = started.group(1);
			tasks.add(task); // one that prints now and then is named every time
		}
		log.add(line);
		if (log.size() > LOG_LINES) {
			log.subList(0, LOG_LINES / 10).clear();
			dropped += LOG_LINES / 10;
		}
	}

	/** What the compilers complained about, errors first. */
	static List<Problem> problems(List<String> log) {
		var found = new LinkedHashMap<String, Problem>();
		for (int i = 0; i < log.size(); i++) {
			var java = JAVAC.matcher(log.get(i));
			var kotlin = KOTLIN.matcher(log.get(i));
			var where = WHERE.matcher(log.get(i));
			Problem problem = null;
			if (java.matches()) {
				// Then the line of code, a caret below it, and sometimes more about the message before or after.
				var more = new ArrayList<String>();
				int column = 0;
				for (int j = i + 1; j < Math.min(log.size(), i + 12); j++) {
					String next = log.get(j);
					if (next.isBlank() || TASK.matcher(next).matches() || JAVAC.matcher(next).matches() || next.strip().matches("\\d+ (errors?|warnings?)|(오류|경고) \\d+개|\\d+개 (오류|경고)")) break;
					if (next.strip().equals("^") && !more.isEmpty()) {
						more.removeLast();
						column = next.indexOf('^') + 1 - (log.get(i).length() - log.get(i).stripLeading().length());
					} else more.add(next);
				}
				String message = (java.group(4) + "\n" + String.join("\n", more.stream().map(text -> text.strip().replaceAll("\\s+", " ")).toList())).strip();
				problem = problem(java.group(1), java.group(2), column, java.group(3).matches("error|오류"), message);
			} else if (kotlin.matches()) {
				problem = problem(log.get(i).contains("file:///") ? URLDecoder.decode(kotlin.group(2).replace("+", "%2B"), StandardCharsets.UTF_8) : kotlin.group(2), kotlin.group(3), Integer.parseInt(kotlin.group(4)), kotlin.group(1).equals("e"), kotlin.group(5));
			} else if (where.matches()) {
				String why = why(log.subList(i, log.size()));
				problem = problem(where.group(1), where.group(2), 0, true, why == null ? "" : why);
				String file = problem.file;
				int line = problem.line;
				if (found.values().stream().anyMatch(one -> one.line == line && one.file.equals(file))) problem = null; // the Kotlin compiler has said it already
			}
			// Gradle repeats the compiler's words at the end.
			if (problem != null) found.putIfAbsent(problem.file + ":" + problem.line + ":" + problem.message.lines().findFirst().orElse(""), problem);
		}
		var sorted = new ArrayList<>(found.values());
		sorted.sort(Comparator.comparing(one -> !one.error));
		return sorted.size() > 200 ? List.copyOf(sorted.subList(0, 200)) : List.copyOf(sorted);
	}

	private static Problem problem(String file, String number, int column, boolean error, String message) {
		int line = Integer.parseInt(number), first = Math.max(1, line - 6);
		List<String> code = List.of();
		try {
			Path path = Path.of(file);
			file = path.toString(); // the compilers do not agree on slashes
			if (Files.size(path) < 4_000_000) {
				// Some old sources are not UTF-8; a few odd letters are better than no code.
				var lines = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).lines().toList();
				if (line <= lines.size()) code = List.copyOf(lines.subList(first - 1, Math.min(lines.size(), line + 6)));
			}
		} catch (IOException | RuntimeException e) {
			// The message alone has to do.
		}
		return new Problem(file, line, column, error, message, code, first);
	}

	/** The part Gradle heads with "What went wrong". */
	static String why(List<String> log) {
		int start = log.indexOf("* What went wrong:");
		if (start < 0) return null;
		var text = new ArrayList<String>();
		for (String line : log.subList(start + 1, log.size())) {
			if (line.startsWith("* ") || text.size() == 40) break;
			text.add(line);
		}
		return String.join("\n", text).strip();
	}

	/** The plugins among the JARs. One plugin may come out of several tasks; the one with its libraries inside counts. */
	private List<Jar> plugins() {
		Map<String, Integer> all;
		synchronized (this) { all = new LinkedHashMap<>(made); }
		var best = new LinkedHashMap<String, Jar>();
		var rank = new LinkedHashMap<String, Integer>();
		all.forEach((file, order) -> {
			Jar jar = file.matches(".*-(sources|javadoc)\\.jar") ? null : read(new File(file));
			if (jar == null || rank.getOrDefault(jar.plugin, -1) > order) return;
			best.put(jar.plugin, jar);
			rank.put(jar.plugin, order);
		});
		return best.values().stream().sorted(Comparator.comparingLong(Jar::bytes).reversed()).toList(); // the small ones come along with the main one
	}

	/** @return null when it is not a plugin */
	static Jar read(File file) {
		try (var zip = new ZipFile(file)) {
			for (String entry : List.of("paper-plugin.yml", "plugin.yml", "velocity-plugin.json")) {
				var about = zip.getEntry(entry);
				if (about == null) continue;
				String text;
				try (var in = zip.getInputStream(about)) {
					text = new String(in.readNBytes(200_000), StandardCharsets.UTF_8);
				}
				boolean velocity = entry.endsWith("json");
				var name = (velocity ? ID : NAME).matcher(text);
				var version = (velocity ? JSON_VERSION : VERSION).matcher(text);
				if (name.find()) return new Jar(file.getPath(), name.group(1), version.find() ? version.group(1) : "", velocity ? "velocity" : "paper", file.length(), file.lastModified());
			}
		} catch (IOException e) {
			// Skipped by its task, or not a JAR.
		}
		return null;
	}
}
