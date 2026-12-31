package org.lazberry.rehearsal.tools;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The texts are written in English; players whose game is in Korean read them from ko.tsv, where {} stands for any text. */
final class Words {
	private record Open(Pattern english, String korean) {}

	private static final Map<String, String> EXACT = new HashMap<>();
	private static final List<Open> OPEN = new ArrayList<>();

	static {
		try (var in = Words.class.getResourceAsStream("/ko.tsv")) {
			for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
				String[] pair = line.split("\t");
				if (!pair[0].contains("{}")) EXACT.put(pair[0], pair[1]);
				else OPEN.add(new Open(Pattern.compile("\\Q" + pair[0].replace("{}", "\\E(.+?)\\Q") + "\\E"), pair[1]));
			}
			OPEN.sort((a, b) -> b.english.pattern().length() - a.english.pattern().length());
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	static boolean isKorean(CommandSender reader) { return reader instanceof Player p && p.locale().getLanguage().equals("ko"); }

	static String in(CommandSender reader, String text) { return isKorean(reader) ? korean(text) : text; }

	static void tell(CommandSender reader, String text) { reader.sendMessage(in(reader, text)); }

	static String korean(String text) {
		if (text.contains("\n")) return String.join("\n", text.lines().map(Words::korean).toList());
		String exact = EXACT.get(text);
		if (exact != null) return exact;
		for (Open open : OPEN) {
			Matcher m = open.english.matcher(text);
			if (!m.matches()) continue;
			String said = open.korean;
			var out = new StringBuilder();
			int group = 0, at = 0;
			for (int next; (next = said.indexOf("{}", at)) >= 0; at = next + 2) out.append(said, at, next).append(korean(m.group(++group)));
			return out.append(said.substring(at)).toString();
		}
		return text;
	}

	private Words() {}
}
