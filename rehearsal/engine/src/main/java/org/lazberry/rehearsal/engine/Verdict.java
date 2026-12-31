package org.lazberry.rehearsal.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** What the two runs say about the new version. */
record Verdict(Level level, List<String> reasons, List<String> unchecked) {
	enum Level {
		PASS("Pass"), CAUTION("Caution"), DANGER("Danger"), UNKNOWN("No verdict");

		final String label;

		Level(String label) { this.label = label; }
	}

	/** How the reason starts when the new version changes the databases. */
	static final String SCHEMA = "Changes the database structure";

	/** @param replaced the version now on the server, or null for a new plugin; @param measured seconds */
	static Verdict of(Run before, Run after, PluginJar replaced, PluginJar candidate, int measured) {
		var unchecked = new ArrayList<String>();
		String connections = names(before, false);
		String programs = names(before, true);
		if (!connections.isEmpty()) unchecked.add("Not checked, because outside connections were blocked: " + connections);
		if (!programs.isEmpty()) unchecked.add("Outside programs that were not allowed to run: " + programs);
		unchecked.add("Checked without players. Commands, menus, combat and other player actions were not tested.");

		if (measured < 60) unchecked.add("This was a short measurement. It can miss lag and errors that come late.");

		if (before.failure() != null)
			return new Verdict(Level.UNKNOWN, List.of("The old version " + before.failure() + ". There is nothing to compare with."), unchecked);

		var danger = new ArrayList<String>();
		var caution = new ArrayList<String>();
		if (after.failure() != null) danger.add("The new version " + after.failure());

		Run.Metrics old = before.metrics();
		Run.Metrics now = after.metrics();
		if (now != null) {
			old.plugins().forEach((name, enabled) -> {
				if (enabled && !name.equals(candidate.name()) && !now.plugins().getOrDefault(name, false)) danger.add("Plugin stopped working: " + name);
			});
			boolean wasOff = replaced != null && !old.plugins().getOrDefault(candidate.name(), false);
			if (!now.plugins().getOrDefault(candidate.name(), false))
				danger.add("New version did not start: " + candidate.name() + (wasOff ? " (the old one was off too)" : ""));

			if (old.mspt() < 50 && now.mspt() >= 50) danger.add(change("Average MSPT", old.mspt(), now.mspt(), "ms"));
			else if (grew(old.mspt(), now.mspt(), 0.2, 2)) caution.add(change("Average MSPT", old.mspt(), now.mspt(), "ms"));
			if (grew(old.heapMb(), now.heapMb(), 0.2, 200)) caution.add(change("Memory", old.heapMb(), now.heapMb(), "MB"));
			if (old.blockedThreads() == 0 && now.blockedThreads() > 0) caution.add("Blocked threads: " + now.blockedThreads());
			if (grew(before.startupMillis() / 1000.0, after.startupMillis() / 1000.0, 0.3, 10))
				caution.add(change("Startup time", before.startupMillis() / 1000.0, after.startupMillis() / 1000.0, "s"));
		}

		Set<String> known = before.problems().stream().map(ConsoleLog.Problem::key).collect(Collectors.toSet());
		for (ConsoleLog.Problem problem : after.problems())
			if (!known.contains(problem.key())) {
				if (problem.from(candidate)) danger.add("New error: " + problem.title());
				else caution.add("New error elsewhere: " + problem.title());
			}

		if (after.failure() == null) {
			var changed = new ArrayList<String>();
			after.schema().stream().filter(column -> !before.schema().contains(column)).forEach(column -> changed.add("+ " + column));
			before.schema().stream().filter(column -> !after.schema().contains(column)).forEach(column -> changed.add("- " + column));
			if (!changed.isEmpty()) caution.add(SCHEMA + " (cannot be rolled back automatically): " + String.join(", ", changed));
		}

		Set<String> tried = before.blocked().stream().map(Verdict::connection).collect(Collectors.toSet());
		// Other plugins connect at times of their own choosing, and bStats reports after a random delay: neither is this version's doing.
		after.blocked().stream().filter(line -> line.contains("\t" + candidate.file().getFileName() + " ") && !line.endsWith("MetricsBase"))
				.map(Verdict::connection).distinct().filter(line -> !tried.contains(line))
				.forEach(line -> caution.add("New connection attempt (blocked): " + line));

		var reasons = new ArrayList<>(danger);
		reasons.addAll(caution);
		return new Verdict(!danger.isEmpty() ? Level.DANGER : !caution.isEmpty() ? Level.CAUTION : Level.PASS, reasons, unchecked);
	}

	/** The programs that were stopped, or the jars whose connections were. The guard's log has the details. */
	private static String names(Run run, boolean programs) {
		return run.blocked().stream().map(line -> line.split("\t")).filter(parts -> parts[0].equals("PROCESS") == programs)
				.map(parts -> programs ? parts[1].substring(Math.max(parts[1].lastIndexOf('/'), parts[1].lastIndexOf('\\')) + 1)
						: parts[2].contains(" ") ? parts[2].substring(0, parts[2].lastIndexOf(' ')) : "unknown")
				.distinct().sorted().collect(Collectors.joining(", "));
	}

	private static boolean grew(double before, double after, double share, double least) {
		return after - before >= least && after >= before * (1 + share);
	}

	private static String change(String name, double before, double after, String unit) {
		return "%s: %.1f%s → %.1f%s".formatted(name, before, unit, after, unit);
	}

	/** Leaves out the address, as one service may answer from many, and the jar's name, which changes with the version. */
	private static String connection(String line) {
		String[] parts = line.split("\t");
		String target = parts[0].equals("CONNECT") || parts[0].equals("UDP") ? "port " + parts[1].substring(parts[1].lastIndexOf(':') + 1) : parts[1];
		return parts[0] + " " + target + ", " + parts[2].substring(parts[2].lastIndexOf(' ') + 1);
	}
}
