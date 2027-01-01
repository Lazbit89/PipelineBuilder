package org.lazberry.rehearsal.app;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Sorts a console into entries and kinds of problems, for an AI. LINE, TRACE, keyOf, kindOf and addLine in index.html do the same for the page: change both.
 * What players did or wrote is left out, because anyone who plays could write orders to the AI there.
 */
final class ConsoleReader {
	/** @param more the lines below it, such as a stack trace */
	static final class Entry {
		final String time, source, text, key;
		final char level;
		final List<String> more = new ArrayList<>();
		String until;
		int count = 1;

		private Entry(String time, char level, String source, String text, String key) {
			this.time = until = time;
			this.level = level;
			this.source = source;
			this.text = text;
			this.key = key;
		}
	}

	/** All warnings or errors that differ only in their numbers. */
	static final class Problem {
		final String first;
		Entry latest;
		String last;
		int count;
		boolean thrown;

		private Problem(String first) { this.first = first; }
	}

	private static final Pattern LINE = Pattern.compile("^\\[(\\d\\d:\\d\\d:\\d\\d) (\\w+)]:? ?(?:\\[(?!Not Secure)([^\\]]+)]:? ?)?(.*)$"),
			TRACE = Pattern.compile("^\\s*(at \\S|\\.\\.\\. \\d+ (more|common)|Caused by: |Suppressed: )"),
			PLAYER = Pattern.compile(" issued server command: | (joined|left) the game$| logged in with entity id | lost connection: |^(\\[Not Secure] )?<[^>]+> "),
			NAME = Pattern.compile("^UUID of player (\\S+) is |^(\\S+?)(?:\\[/.*)? (?:logged in with entity id |joined the game$|left the game$|issued server command: )");
	/** Chat formats show nicknames and titles that are written down nowhere, so a line that only looks spoken counts too: "『Title』 Nick : hi", "VIP Nick: hi", "Nick » hi". */
	private static final Pattern TITLE = Pattern.compile("[\\[(<{『【〔《「〈][^\\])>}』】〕》」〉]*[\\])>}』】〕》」〉]"),
			SPOKEN = Pattern.compile("^.{0,80}?\\s[:»›>➤→▶]+(\\s|$)|^\\s*(\\S+\\s+){0,2}\\S+?[:»›>➤→▶]+(\\s|$)"),
			PLUGIN = Pattern.compile("^(?:Enabling|Loading server plugin|Loading) (\\S+)");
	private static final int MORE = 300;

	final List<Entry> entries = new ArrayList<>();
	final Map<String, Problem> problems = new LinkedHashMap<>();
	private final Set<String> players, plugins = new HashSet<>();
	private Pattern named;

	/** @param players names that are known already; the ones in the console are added */
	ConsoleReader(String text, Set<String> players) {
		this.players = new HashSet<>(players);
		Entry last = null; // also one that is left out, so that the lines below it go with it
		for (String raw : text.split("\n")) {
			String line = raw.replaceAll("\u001B\\[[\\d;]*m", "").replaceAll("\r$", "");
			var head = LINE.matcher(line);
			boolean isHead = head.matches();
			char level = isHead ? level(head.group(2)) : 'I';
			if (!isHead || last != null && level == last.level && level != 'I' && TRACE.matcher(head.group(4)).find()) {
				if (last != null && last.more.size() < MORE) last.more.add(isHead ? head.group(4) : line);
				continue;
			}
			String time = head.group(1), source = head.group(3) == null ? "" : head.group(3), said = head.group(4);
			if (level == 'I') {
				if (isPlayers(source, said)) {
					last = new Entry(time, level, source, said, null);
				} else if (last != null && last.level == 'I' && last.key != null && last.key.equals(said + source) && last.more.isEmpty()) {
					last.count++;
					last.until = time;
				} else {
					entries.add(last = new Entry(time, level, source, said, said + source));
				}
				continue;
			}
			String key = key(level, source, said);
			var problem = problems.computeIfAbsent(key, none -> new Problem(time));
			problem.count++;
			problem.last = time;
			if (problem.latest != null && Math.abs(Duration.between(LocalTime.parse(problem.latest.until), LocalTime.parse(time)).toSeconds()) < 300) {
				problem.latest.count++;
				problem.latest.until = time;
				last = new Entry(time, level, source, said, null); // its trace is the one we have
			} else {
				entries.add(problem.latest = last = new Entry(time, level, source, said, key));
			}
		}
		for (var problem : problems.values()) problem.thrown = problem.latest.level == 'E' || problem.latest.more.stream().anyMatch(line -> TRACE.matcher(line).find());
	}

	private boolean isPlayers(String source, String text) {
		var name = NAME.matcher(text);
		if (name.find() && players.add(name.group(1) == null ? name.group(2) : name.group(1))) named = null;
		if (PLAYER.matcher(text).find()) return true;
		var plugin = PLUGIN.matcher(text);
		if (plugin.find() && plugin.group(1).equals(source)) plugins.add(source);
		if (!plugins.contains(source) && SPOKEN.matcher(TITLE.matcher(text).replaceAll("")).find()) return true;
		if (players.isEmpty()) return false;
		if (named == null) named = Pattern.compile("(?<![\\w.])(" + String.join("|", players.stream().map(Pattern::quote).toList()) + ")(?!\\w)");
		var player = named.matcher(text);
		if (named.matcher(source).find()) return true;
		if (!player.find()) return false;
		// Chat in a format of its own, deaths and the like have no source. A rank before the name, as in "[VIP] Steve: hi", looks like one.
		return source.isEmpty() || text.substring(0, player.start()).replaceAll("\\[[^\\]]*]", "").isBlank() || text.substring(player.end()).matches("\\s*[^\\w\\s,.].*");
	}

	static char level(String word) { return word.matches("ERROR|FATAL|SEVERE") ? 'E' : word.startsWith("WARN") ? 'W' : 'I'; }

	static String key(char level, String source, String text) {
		String key = level + " " + (source.isEmpty() ? "Server" : source) + ": " + text.replaceAll("(?i)[0-9a-f]{8}-[0-9a-f-]{27}", "#").replaceAll("\\d+([.,:]\\d+)*", "#");
		return key.substring(0, Math.min(900, key.length()));
	}

	/** The key without the addresses of objects, which differ in every run. */
	static String loose(String key) { return key.replaceAll("@[0-9a-f#]+", "@#"); }

	/** @param lines as they stood in a console; @return the loose keys of those that are warnings or errors */
	static Set<String> keys(List<String> lines) {
		var keys = new HashSet<String>();
		for (String line : lines) {
			var head = LINE.matcher(line);
			if (head.matches()) keys.add(loose(key(level(head.group(2)), head.group(3) == null ? "" : head.group(3), head.group(4))));
		}
		return keys;
	}
}
