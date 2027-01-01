package org.lazberry.rehearsal.probe;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.google.gson.Gson;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/** Measures the cloned server from inside. Only ever installed in a clone. */
public final class Probe extends JavaPlugin implements Listener {
	private final Path folder = Path.of(System.getProperty("rehearsal.out"));
	private final long settle = Long.getLong("rehearsal.settle") * 1_000_000_000L;
	private final long measure = Long.getLong("rehearsal.measure") * 1_000_000_000L;
	private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();

	private long loaded;
	private long start;
	private long cpuStart;
	private long nextSample;
	private int ticks;
	private double tickMillis;
	private double worstTick;
	private int blocked;

	@Override
	public void onEnable() {
		getServer().getPluginManager().registerEvents(this, this);
	}

	@EventHandler
	void onLoad(ServerLoadEvent event) throws IOException {
		loaded = System.nanoTime();
		write("ready.json", Map.of("startupMillis",
				System.currentTimeMillis() - ManagementFactory.getRuntimeMXBean().getStartTime()));
	}

	@EventHandler
	void onTick(ServerTickEndEvent event) throws IOException {
		long now = System.nanoTime();
		if (loaded == 0 || now - loaded < settle) return;
		if (start == 0) {
			start = nextSample = now;
			cpuStart = threads.getCurrentThreadCpuTime();
			return;
		}
		ticks++;
		tickMillis += event.getTickDuration();
		worstTick = Math.max(worstTick, event.getTickDuration());
		if (now >= nextSample) {
			nextSample += 1_000_000_000L;
			int count = 0;
			for (ThreadInfo info : threads.getThreadInfo(threads.getAllThreadIds()))
				if (info != null && info.getThreadState() == Thread.State.BLOCKED) count++;
			blocked = Math.max(blocked, count);
		}
		if (now - start < measure) return;

		event.getHandlers().unregister((Listener) this);
		double seconds = (now - start) / 1e9;
		double cpu = (threads.getCurrentThreadCpuTime() - cpuStart) / 1e9;
		System.gc();
		var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
		var plugins = new TreeMap<String, Boolean>();
		for (var plugin : getServer().getPluginManager().getPlugins())
			if (plugin != this) plugins.put(plugin.getName(), plugin.isEnabled());
		write("done.json", Map.of(
				"plugins", plugins,
				"tps", ticks / seconds,
				"mspt", tickMillis / ticks,
				"worstTick", worstTick,
				"mainThreadCpu", cpu / seconds * 100,
				"heapMb", heap.getUsed() / 1048576.0,
				"blockedThreads", blocked));
	}

	/** Written aside and moved, so the engine never reads half a file. */
	private void write(String name, Object value) throws IOException {
		Path part = folder.resolve(name + ".part");
		Files.writeString(part, new Gson().toJson(value));
		Files.move(part, folder.resolve(name), StandardCopyOption.ATOMIC_MOVE);
	}
}
