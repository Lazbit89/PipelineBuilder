package org.lazberry.rehearsal.app;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Small additions to Gradle, Java and YAML files that leave everything else in them as it is. */
final class Edit {
	private static final Pattern INDENT = Pattern.compile("(?m)^(\\t| {2,8})\\S");

	static String eol(String text) { return text.contains("\r\n") ? "\r\n" : "\n"; }

	/** One step of indentation, as the file has it. */
	static String indent(String text) {
		var first = INDENT.matcher(text);
		return first.find() ? first.group(1) : "    ";
	}

	/** @return where the inside of {@code name { }} starts and ends within a part of the text, not looking into other blocks, or null */
	static int[] block(String text, int[] within, String name) { return find(text, within, name, false); }

	static int[] block(String text, String name) { return block(text, all(text), name); }

	/** Like block, but inside of other blocks too, and after a dot. */
	static int[] anywhere(String text, String name) { return find(text, all(text), name, true); }

	private static int[] all(String text) { return new int[]{0, text.length()}; }

	private static int[] find(String text, int[] within, String name, boolean deep) {
		for (int i = within[0], depth = 0; i < within[1]; i++) {
			int after = skip(text, i);
			if (after > i) {
				i = after - 1;
				continue;
			}
			char c = text.charAt(i);
			if (c == '{' || c == '(') depth++;
			else if (c == '}' || c == ')') depth--;
			else if ((deep || depth == 0) && word(text, i, name) && (deep || i == 0 || text.charAt(i - 1) != '.')) {
				int open = space(text, i + name.length());
				if (open < within[1] && text.charAt(open) == '{') return new int[]{open + 1, close(text, open)};
			}
		}
		return null;
	}

	/** @return the inside of a method without a result, or null */
	static int[] method(String text, String name) {
		for (int i = 0; i < text.length(); i++) {
			int after = skip(text, i);
			if (after > i) {
				i = after - 1;
				continue;
			}
			if (!word(text, i, name) || !text.substring(0, i).stripTrailing().endsWith("void")) continue;
			int open = space(text, i + name.length());
			if (open >= text.length() || text.charAt(open) != '(') continue;
			open = space(text, close(text, open) + 1);
			if (open < text.length() && text.charAt(open) == '{') return new int[]{open + 1, close(text, open)};
		}
		return null;
	}

	private static boolean word(String text, int at, String name) {
		int end = at + name.length();
		return text.startsWith(name, at) && (at == 0 || !Character.isJavaIdentifierPart(text.charAt(at - 1))) && (end == text.length() || !Character.isJavaIdentifierPart(text.charAt(end)));
	}

	private static int space(String text, int at) {
		while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
		return at;
	}

	/** @return the place of the bracket that closes the one at open */
	private static int close(String text, int open) {
		for (int i = open, depth = 0; i < text.length(); i++) {
			int after = skip(text, i);
			if (after > i) {
				i = after - 1;
				continue;
			}
			char c = text.charAt(i);
			if (c == '{' || c == '(') depth++;
			else if ((c == '}' || c == ')') && --depth == 0) return i;
		}
		throw new IllegalArgumentException("A bracket in this file is never closed.");
	}

	/** @return the end of the text in quotes or the comment that starts here, or the same place */
	private static int skip(String text, int at) {
		String end = text.startsWith("//", at) ? "\n" : text.startsWith("/*", at) ? "*/" : text.startsWith("\"\"\"", at) ? "\"\"\"" : null;
		if (end != null) {
			int found = text.indexOf(end, at + end.length());
			return found < 0 ? text.length() : found + end.length();
		}
		char quote = text.charAt(at);
		if (quote != '"' && quote != '\'') return at;
		for (int i = at + 1; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '\\') i++;
			else if (c == quote || c == '\n') return i + 1;
		}
		return text.length();
	}

	/** Puts lines at the end of a block. */
	static String last(String text, int[] block, String... lines) {
		String eol = eol(text), outer = lead(text, block[0] - 1);
		int start = text.lastIndexOf('\n', block[1] - 1) + 1;
		boolean alone = start >= block[0] && text.substring(start, block[1]).isBlank(); // the closing bracket has its own line
		return alone ? text.substring(0, start) + lines(text, outer, lines) + text.substring(start)
				: text.substring(0, block[1]).stripTrailing() + eol + lines(text, outer, lines) + outer + text.substring(block[1]);
	}

	/** Puts lines at the start of a block. */
	static String first(String text, int[] block, String... lines) {
		String eol = eol(text), outer = lead(text, block[0] - 1), rest = text.substring(block[0]);
		int line = rest.indexOf('\n');
		if (line >= 0 && rest.substring(0, line).isBlank() && block[0] + line < block[1]) return text.substring(0, block[0]) + eol + lines(text, outer, lines) + rest.substring(line + 1);
		return text.substring(0, block[0]) + eol + lines(text, outer, lines) + outer + (block[1] > block[0] && !text.substring(block[0], block[1]).isBlank() ? indent(text) : "") + rest.stripLeading();
	}

	private static String lines(String text, String outer, String... lines) {
		return Arrays.stream(lines).map(line -> outer + indent(text) + line + eol(text)).collect(Collectors.joining());
	}

	private static String lead(String text, int at) {
		int start = text.lastIndexOf('\n', at) + 1, end = start;
		while (end < text.length() && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) end++;
		return text.substring(start, end);
	}

	/** Puts text at the end of a file, as a part of its own when the file already has something. */
	static String append(String text, String more, boolean apart) {
		String eol = eol(text), head = text.stripTrailing();
		return (head.isEmpty() ? "" : head + eol + (apart ? eol : "")) + more.strip().replace("\n", eol) + eol;
	}

	private static Matcher key(String yml, String key) { return Pattern.compile("(?m)^" + Pattern.quote(key) + ":[ \\t]*([^#\\r\\n]*)").matcher(yml); }

	/** Adds a name to a list at the top level, in the form the list already has. */
	static String list(String yml, String key, String value) {
		var at = key(yml, key);
		if (!at.find()) return append(yml, key + ": [" + value + "]", false);
		String now = at.group(1).strip();
		if (now.startsWith("[") && !now.endsWith("]")) throw new IllegalArgumentException("The list \"" + key + "\" is written over several lines. Add " + value + " by hand.");
		if (now.isEmpty()) {
			var item = Pattern.compile("\\G\\r?\\n([ \\t]*)- [^\\r\\n]*").matcher(yml);
			int end = -1, from = at.end();
			String lead = "";
			for (; item.find(from); from = end) {
				end = item.end();
				lead = item.group(1);
			}
			if (end >= 0) return yml.substring(0, end) + eol(yml) + lead + "- " + value + yml.substring(end);
		}
		String inside = now.startsWith("[") ? now.substring(1, now.length() - 1).strip() : now;
		String gap = at.group(1).substring(at.group(1).stripTrailing().length()); // in front of a comment
		return yml.substring(0, at.start()) + key + ": [" + (inside.isEmpty() ? "" : inside + ", ") + value + "]" + gap + yml.substring(at.end());
	}

	/** Takes a name out of a list at the top level, and the list too when it was the last one. */
	static String unlist(String yml, String key, String value) {
		var at = key(yml, key);
		if (!at.find()) return yml;
		String now = at.group(1).strip();
		if (now.startsWith("[") && now.endsWith("]") || !now.isEmpty()) {
			String rest = Arrays.stream(now.replaceAll("^\\[|]$", "").split(",")).map(String::strip).filter(one -> !one.isEmpty() && !one.replaceAll("[\"']", "").equals(value)).collect(Collectors.joining(", "));
			if (!rest.isEmpty()) return yml.substring(0, at.start(1)) + "[" + rest + "]" + yml.substring(at.start(1) + at.group(1).stripTrailing().length());
			int end = yml.indexOf('\n', at.start());
			return yml.substring(0, at.start()) + (end < 0 ? "" : yml.substring(end + 1));
		}
		var item = Pattern.compile("\\G\\r?\\n[ \\t]*- +[\"']?([^\"'#\\r\\n]*?)[\"']?[ \\t]*(?:#[^\\r\\n]*)?(?=\\r?\\n|$)").matcher(yml);
		int count = 0, start = -1, stop = -1;
		for (int from = at.end(); item.find(from); from = item.end(), count++)
			if (item.group(1).equals(value)) {
				start = item.start();
				stop = item.end();
			}
		if (start < 0) return yml;
		if (count == 1) start = at.start();
		String rest = yml.substring(stop);
		return yml.substring(0, start) + (count == 1 ? rest.replaceFirst("^\\r?\\n", "") : rest);
	}

	/** Adds an entry with its own lines below a key at the top level. */
	static String entry(String yml, String key, String name, String... lines) {
		var at = key(yml, key);
		String eol = eol(yml);
		boolean there = at.find();
		if (there && !at.group(1).strip().matches("|\\{\\s*}")) throw new IllegalArgumentException("The part \"" + key + "\" has an unusual form. Add " + name + " by hand.");
		String lead = "  ";
		if (there) {
			var child = Pattern.compile("\\G[^\\r\\n]*\\r?\\n([ \\t]+)\\S").matcher(yml);
			if (child.find(at.end())) lead = child.group(1);
		}
		String step = lead, entry = lead + name + ":" + eol + Arrays.stream(lines).map(line -> step + step + line + eol).collect(Collectors.joining());
		if (!there) return append(yml, key + ":\n" + entry.replace("\r\n", "\n").stripTrailing(), false);
		int line = yml.indexOf('\n', at.start());
		return yml.substring(0, at.start()) + key + ":" + eol + entry + (line < 0 ? "" : yml.substring(line + 1));
	}

	private Edit() {}
}
