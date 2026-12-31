package org.lazberry.rehearsal.tools;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.destroystokyo.paper.event.server.ServerTickStartEvent;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Level;

/**
 * Writes one line a minute about the server's speed, and what the main thread was doing in ticks that took long.
 * The lines are in {@code performance/<day>.jsonl}, where the app reads them.
 */
final class Performance implements Listener, Tools.Tool {
	private static final long LOOK_MILLIS = 50, MINUTE_NANOS = 60_000_000_000L, PAUSE_NANOS = 1_000_000_000L;
	/** From here on a tick counts as lag; from there on it is noted before it ends, for it may never. */
	private static final long LAG_MILLIS = 200, STUCK_MILLIS = 10_000;
	private static final int KEEP_DAYS = 14, LAGS_A_MINUTE = 3, FRAMES = 30, THREADS = 5;

	private record Tick(long start, double millis) {}

	private final Tools plugin;
	private final Path folder;
	private final Thread main = Thread.currentThread(), watcher;
	private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
	private final com.sun.management.OperatingSystemMXBean computer = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
	private volatile boolean stopped;

	/** When the present tick began, or 0 between two. */
	private volatile long tickStart;
	private final ConcurrentLinkedQueue<Tick> ticks = new ConcurrentLinkedQueue<>();

	// The watcher's own.
	private final Map<Long, Long> lastCpu = new HashMap<>();
	private final Map<String, String> owners = new HashMap<>();
	private final List<StackTraceElement[]> samples = new ArrayList<>();
	private long sampled, noted;
	private final List<JsonObject> lags = new ArrayList<>();
	private double sum, worst;
	/** How long the ticks were apart, without the times when an empty server paused. */
	private double apart;
	private long previousStart, previousEnd;
	private int gaps;
	private int count;

	Performance(Tools plugin) throws IOException {
		this.plugin = plugin;
		folder = Files.createDirectories(plugin.folder().resolve("performance"));
		Bukkit.getPluginManager().registerEvents(this, plugin);
		watcher = Thread.ofPlatform().daemon().name("ServerTools-Performance").start(this::watch);
	}

	@Override
	public void stop(boolean closing) {
		HandlerList.unregisterAll(this);
		stopped = true;
		watcher.interrupt();
		try {
			watcher.join(3000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@EventHandler(priority = EventPriority.LOWEST)
	void onStart(ServerTickStartEvent event) { tickStart = System.nanoTime(); }

	@EventHandler(priority = EventPriority.MONITOR)
	void onEnd(ServerTickEndEvent event) {
		long start = tickStart;
		tickStart = 0;
		if (start != 0) ticks.add(new Tick(start, (System.nanoTime() - start) / 1e6));
	}

	private void watch() {
		long minute = System.nanoTime();
		cpu(1);
		computer.getProcessCpuLoad();
		forget();
		while (!stopped) {
			try {
				Thread.sleep(LOOK_MILLIS);
			} catch (InterruptedException e) {
				break;
			}
			try {
				sample();
				long now = System.nanoTime();
				if (now - minute < MINUTE_NANOS) continue;
				write(now - minute);
				minute = now;
			} catch (IOException | RuntimeException e) {
				plugin.getLogger().log(Level.WARNING, "Could not record the performance", e);
				minute = System.nanoTime();
			}
		}
		try {
			sample();
			if (count > 0) write(System.nanoTime() - minute);
		} catch (IOException | RuntimeException e) {
			plugin.getLogger().log(Level.WARNING, "Could not record the performance", e);
		}
	}

	private void sample() throws IOException {
		for (Tick tick; (tick = ticks.poll()) != null; ) {
			sum += tick.millis;
			worst = Math.max(worst, tick.millis);
			count++;
			if (previousStart != 0 && tick.start - previousEnd < PAUSE_NANOS) {
				apart += (tick.start - previousStart) / 1e6;
				gaps++;
			}
			previousStart = tick.start;
			previousEnd = tick.start + (long) (tick.millis * 1e6);
			if (tick.start == sampled) {
				if (tick.millis >= LAG_MILLIS) lags.add(lag(tick.start, tick.millis));
				sampled = 0;
				samples.clear();
			}
		}
		long start = tickStart, took = (System.nanoTime() - start) / 1_000_000;
		if (start == 0 || took < LAG_MILLIS / 2) return;
		var trace = main.getStackTrace();
		if (tickStart != start) return; // it ended meanwhile
		if (sampled != start) samples.clear();
		sampled = start;
		if (samples.size() < 400) samples.add(trace);
		if (took < STUCK_MILLIS || noted == start) return;
		noted = start;
		var stuck = lag(start, took);
		stuck.addProperty("stuck", true);
		append(List.of(stuck));
	}

	/** Which plugin the main thread was in most of the time, and where. */
	private JsonObject lag(long start, double millis) {
		record Place(String plugin, String where) {}
		var places = new HashMap<Place, Integer>();
		var examples = new HashMap<Place, StackTraceElement[]>();
		for (var trace : samples) {
			Place place = null;
			for (var frame : trace) {
				String owner = owner(frame.getClassName());
				if (owner.isEmpty()) continue;
				place = new Place(owner, frame.getClassName() + "." + frame.getMethodName() + " (" + frame.getFileName() + ":" + frame.getLineNumber() + ")");
				break;
			}
			if (place == null) place = new Place("", trace.length == 0 ? "" : trace[0].getClassName() + "." + trace[0].getMethodName());
			places.merge(place, 1, Integer::sum);
			examples.putIfAbsent(place, trace);
		}
		var lag = new JsonObject();
		lag.addProperty("t", System.currentTimeMillis() - (System.nanoTime() - start) / 1_000_000);
		lag.addProperty("lag", Math.round(millis));
		var most = places.entrySet().stream().max(Map.Entry.comparingByValue());
		if (most.isEmpty()) return lag;
		var place = most.get().getKey();
		lag.addProperty("plugin", place.plugin);
		lag.addProperty("where", place.where);
		var text = new StringBuilder();
		var trace = examples.get(place);
		for (int i = 0; i < Math.min(FRAMES, trace.length); i++) text.append(trace[i]).append('\n');
		lag.addProperty("trace", text.toString());
		return lag;
	}

	/** The plugin that has this class, or "" for the server and for us. */
	private String owner(String name) {
		if (name.matches("(java|javax|jdk|sun|net\\.minecraft|com\\.mojang|org\\.bukkit|io\\.papermc|com\\.destroystokyo|ca\\.spottedleaf|io\\.netty)\\..*")) return "";
		return owners.computeIfAbsent(name.replaceAll("\\$\\$Lambda.*", ""), type -> {
			for (var other : Bukkit.getPluginManager().getPlugins()) {
				var loader = other.getClass().getClassLoader();
				try {
					if (other != plugin && Class.forName(type, false, loader).getClassLoader() == loader) return other.getName();
				} catch (ClassNotFoundException | LinkageError e) {
					// Not in this one.
				}
			}
			return "";
		});
	}

	private void write(long nanos) throws IOException {
		var line = new JsonObject();
		line.addProperty("t", System.currentTimeMillis());
		if (count > 0) {
			if (gaps > 0) line.addProperty("tps", round(Math.min(20, 1000 * gaps / apart)));
			line.addProperty("mspt", round(sum / count));
			line.addProperty("worst", round(worst));
		}
		line.addProperty("cpu", round(Math.max(0, computer.getProcessCpuLoad()) * 100));
		var runtime = Runtime.getRuntime();
		line.addProperty("memory", runtime.totalMemory() - runtime.freeMemory() >> 20);
		line.addProperty("maxMemory", runtime.maxMemory() >> 20);
		line.addProperty("players", Bukkit.getOnlinePlayers().size());
		line.add("threads", cpu(nanos));
		sum = worst = apart = count = gaps = 0;
		lags.sort(Comparator.comparingLong(lag -> -lag.get("lag").getAsLong()));
		var lines = new ArrayList<>(lags.subList(0, Math.min(LAGS_A_MINUTE, lags.size())));
		lags.clear();
		lines.add(line);
		append(lines);
	}

	/** The groups of threads that used most since the last time, in percent of one core. "Worker-1" and "Worker-2" are one. */
	private JsonArray cpu(long nanos) {
		var used = new HashMap<String, Long>();
		var now = new HashMap<Long, Long>();
		for (var info : threads.getThreadInfo(threads.getAllThreadIds())) {
			if (info == null) continue; // ended meanwhile
			long total = threads.getThreadCpuTime(info.getThreadId());
			if (total < 0) continue;
			now.put(info.getThreadId(), total);
			used.merge(info.getThreadName().replaceAll("\\d+", "#"), total - lastCpu.getOrDefault(info.getThreadId(), 0L), Long::sum);
		}
		lastCpu.clear();
		lastCpu.putAll(now);
		var top = new JsonArray();
		used.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(THREADS).forEach(entry -> {
			var one = new JsonArray();
			one.add(entry.getKey());
			one.add(round(entry.getValue() * 100.0 / nanos));
			top.add(one);
		});
		return top;
	}

	private void append(List<JsonObject> lines) throws IOException {
		Path file = folder.resolve(LocalDate.now() + ".jsonl");
		if (!Files.exists(file)) forget();
		Files.write(file, lines.stream().map(JsonObject::toString).toList(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	private void forget() {
		String before = LocalDate.now().minusDays(KEEP_DAYS) + ".jsonl";
		try (var files = Files.newDirectoryStream(folder, "????-??-??.jsonl")) {
			for (Path file : files) if (file.getFileName().toString().compareTo(before) < 0) Files.delete(file);
		} catch (IOException e) {
			plugin.getLogger().log(Level.WARNING, "Could not delete old performance records", e);
		}
	}

	private static double round(double value) { return Math.round(value * 10) / 10.0; }
}
