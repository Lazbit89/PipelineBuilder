package org.lazberry.rehearsal.helper;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What the plugin has recorded about a server's speed, made small enough to draw. */
final class Performance {
	private static final int LAGS = 100;

	/** Means over a stretch of time; {@code worst} is the longest tick in it. Null where nothing was measured. */
	record Point(long t, Double mspt, Double worst, Double tps, Double cpu, Double memory, Double players) {}

	/** @param lags newest first; @param threads who used most in the last minute; @param step milliseconds from one point to the next */
	record Report(List<Point> points, List<JsonObject> lags, JsonArray threads, double maxMemory, long step) {}

	/** Adds up as it reads, since two weeks are 20,000 lines. */
	private static final class Sum {
		private final Map<String, DoubleSummaryStatistics> all = new HashMap<>();

		void add(JsonObject line) {
			for (String name : List.of("mspt", "worst", "tps", "cpu", "memory", "players"))
				if (line.has(name)) all.computeIfAbsent(name, key -> new DoubleSummaryStatistics()).accept(line.get(name).getAsDouble());
		}

		private Double mean(String name) { return all.containsKey(name) ? Math.round(all.get(name).getAverage() * 10) / 10.0 : null; }

		Point point(long t) {
			return new Point(t, mean("mspt"), all.containsKey("worst") ? all.get("worst").getMax() : null, mean("tps"), mean("cpu"), mean("memory"), mean("players"));
		}
	}

	static Report read(Path folder, int hours, long now) throws IOException {
		long from = now - hours * 3_600_000L, step = hours <= 1 ? 60_000 : hours <= 24 ? 300_000 : 1_800_000;
		var buckets = new TreeMap<Long, Sum>();
		var lags = new TreeMap<Long, JsonObject>(); // one that was stuck is written again when it ended
		JsonObject last = null;
		var zone = ZoneId.systemDefault();
		for (var day = LocalDate.ofInstant(Instant.ofEpochMilli(from), zone); !day.isAfter(LocalDate.ofInstant(Instant.ofEpochMilli(now), zone)); day = day.plusDays(1)) {
			Path file = folder.resolve(day + ".jsonl");
			if (!Files.exists(file)) continue;
			try (var lines = Files.newBufferedReader(file)) {
				for (String text; (text = lines.readLine()) != null; ) {
					JsonObject line;
					try {
						line = JsonParser.parseString(text).getAsJsonObject();
					} catch (JsonSyntaxException | IllegalStateException e) {
						continue; // cut off by a crash, or being written
					}
					long t = line.get("t").getAsLong();
					if (t < from || t > now) continue;
					if (line.has("lag")) {
						lags.keySet().removeIf(other -> Math.abs(other - t) < 50);
						lags.put(t, line);
						if (lags.size() > LAGS) lags.remove(lags.firstEntry().getKey());
					} else {
						last = line;
						buckets.computeIfAbsent(t / step * step, key -> new Sum()).add(line);
					}
				}
			}
		}
		var points = new ArrayList<Point>();
		buckets.forEach((t, sum) -> points.add(sum.point(t)));
		return new Report(points, new ArrayList<>(lags.descendingMap().values()), last == null ? new JsonArray() : last.getAsJsonArray("threads"),
				last == null ? 0 : last.get("maxMemory").getAsDouble(), step);
	}

	private Performance() {}
}
