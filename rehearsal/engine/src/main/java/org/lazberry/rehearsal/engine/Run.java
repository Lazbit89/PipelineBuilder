package org.lazberry.rehearsal.engine;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * One start of a cloned server.
 * @param failure why it did not get through the measurement, or null
 * @param blocked what the guard stopped, as {@code kind, address, caller}
 */
record Run(String failure, long startupMillis, Metrics metrics, List<ConsoleLog.Problem> problems, List<String> blocked, List<String> schema) {
	record Metrics(Map<String, Boolean> plugins, double tps, double mspt, double worstTick,
	               double mainThreadCpu, double heapMb, int blockedThreads) {}

	private record Ready(long startupMillis) {}

	/** @param out receives the console, the guard's log and the probe's files; stays inside the run folder */
	static Run start(Config config, Path server, Path out, Path guard, Path pidFile, Databases databases) throws Exception {
		Files.createDirectories(out);
		Path console = out.resolve("console.log");
		Path guardLog = out.resolve("guard.log");
		try (var standIns = databases.start()) {
			var command = new ArrayList<>(List.of(config.java()));
			command.addAll(config.jvmArgs());
			command.addAll(List.of("-javaagent:" + guard + "=" + guardLog + standIns.redirects.stream().map(rule -> "|" + rule).collect(Collectors.joining()),
					"-Dio.netty.transport.noNative=true", // the guard cannot see native sockets
					"-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
					"-Drehearsal.out=" + out, "-Drehearsal.settle=" + config.settle(), "-Drehearsal.measure=" + config.measure(),
					"-jar", config.jar(), "nogui"));
			var builder = new ProcessBuilder(command).directory(server.toFile()).redirectErrorStream(true).redirectOutput(console.toFile());
			if (config.mysql() != null) builder.environment().remove(config.mysql().passwordEnv());
			if (config.redis() != null && config.redis().passwordEnv() != null) builder.environment().remove(config.redis().passwordEnv());
			try (var awake = new Awake(); Child child = new Child(builder, pidFile)) {
				Process process = child.process;
				String failure = null;
				if (!await(process, out.resolve("ready.json"), config.startup()))
					failure = process.isAlive() ? "did not start within " + config.startup() + " seconds" : "stopped while it was starting";
				else if (!await(process, out.resolve("done.json"), config.settle() + config.measure() + 60))
					failure = process.isAlive() ? "froze during the measurement" : "stopped after it had started";

				if (process.isAlive()) {
					try (var input = process.outputWriter()) {
						input.write("stop\n");
					} catch (IOException e) {
						// It died just now; the wait below notices.
					}
					if (!process.waitFor(60, TimeUnit.SECONDS)) {
						process.destroyForcibly().waitFor();
						if (failure == null) failure = "did not shut down within 60 seconds";
					}
				}
				var gson = new Gson();
				var ready = failure != null && !Files.exists(out.resolve("ready.json")) ? new Ready(0)
						: gson.fromJson(Files.readString(out.resolve("ready.json")), Ready.class);
				var metrics = Files.exists(out.resolve("done.json"))
						? gson.fromJson(Files.readString(out.resolve("done.json")), Metrics.class) : null;
				var lines = new String(Files.readAllBytes(console), StandardCharsets.UTF_8).lines().toList();
				var blocked = Files.exists(guardLog) ? Files.readAllLines(guardLog) : List.<String>of();
				List<ConsoleLog.Problem> problems;
				try {
					problems = ConsoleLog.problems(lines);
				} catch (Stop e) {
					if (failure == null) throw e;
					problems = List.of(); // it died before logging anything
				}
				return new Run(failure, ready.startupMillis(), metrics, problems, blocked, standIns.schema());
			}
		}
	}

	private static boolean await(Process process, Path file, int seconds) throws InterruptedException {
		long end = System.nanoTime() + seconds * 1_000_000_000L;
		while (!Files.exists(file)) {
			if (!process.isAlive() || System.nanoTime() > end) return Files.exists(file);
			Thread.sleep(200);
		}
		return true;
	}
}
