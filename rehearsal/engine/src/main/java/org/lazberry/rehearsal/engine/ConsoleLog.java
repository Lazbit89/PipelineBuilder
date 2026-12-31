package org.lazberry.rehearsal.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Finds the errors in a Paper console log and groups the ones that repeat. */
final class ConsoleLog {
	/** @param key the same for every repeat, in both runs; @param text the full entry as first seen */
	record Problem(String key, String title, String text) {
		/** Paper prints the jar's name in stack traces and the plugin's name in front of its messages. */
		boolean from(PluginJar plugin) {
			return text.contains(plugin.file().getFileName().toString())
					|| Pattern.compile("(?<![\\w-])" + Pattern.quote(plugin.name()) + "(?![\\w-])").matcher(title).find();
		}
	}

	private static final Pattern ENTRY = Pattern.compile("^\\[\\d\\d:\\d\\d:\\d\\d (\\w+)]: (.*)$");
	private static final Pattern THROWN = Pattern.compile("\\b[\\w.$]+(Exception|Error)\\b");

	static List<Problem> problems(List<String> lines) {
		Map<String, Problem> found = new LinkedHashMap<>();
		var entry = new ArrayList<String>();
		String level = null;
		boolean any = false;
		for (String raw : lines) {
			String line = raw.replaceAll("\u001B\\[[;\\d]*m", "");
			var start = ENTRY.matcher(line);
			if (start.matches()) {
				any = true;
				add(found, level, entry);
				entry.clear();
				level = start.group(1);
				entry.add(start.group(2));
			} else if (level != null) {
				entry.add(line);
			}
		}
		add(found, level, entry);
		if (!any) throw new Stop("The format of the server log is unknown, so errors cannot be checked.");
		return List.copyOf(found.values());
	}

	private static void add(Map<String, Problem> found, String level, List<String> entry) {
		if (level == null) return;
		boolean error = level.equals("ERROR") || level.equals("FATAL") || level.equals("SEVERE");
		// printStackTrace() and warnings with an exception arrive as WARN.
		boolean thrown = level.equals("WARN") && entry.stream().anyMatch(line -> THROWN.matcher(line).find());
		if (!error && !thrown) return;
		var key = new StringBuilder(plain(entry.getFirst()));
		for (String line : entry.subList(1, entry.size()))
			if (!line.startsWith("\t") && !line.isBlank()) key.append('\n').append(plain(line));
		found.putIfAbsent(key.toString(), new Problem(key.toString(), entry.getFirst(), String.join("\n", entry)));
	}

	/** Drops what changes from run to run: blocked addresses, ids and numbers. */
	private static String plain(String line) {
		return line.replaceAll("blocked (\\w+) \\S+", "blocked $1")
				.replaceAll("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", "#")
				.replaceAll("@[0-9a-f]+", "@#")
				.replaceAll("\\d+", "#");
	}

	private ConsoleLog() {}
}
