package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** A process that must not outlive the rehearsal: it is ended on close, on exit, or by the next start after a crash. */
final class Child implements AutoCloseable {
	final Process process;
	private final Path pidFile;
	private final Thread kill;

	Child(ProcessBuilder builder, Path pidFile) throws IOException {
		this.pidFile = pidFile;
		process = builder.start();
		kill = new Thread(process::destroyForcibly);
		Runtime.getRuntime().addShutdownHook(kill);
		Files.writeString(pidFile, process.pid() + " " + started(process.toHandle()));
	}

	/** Ends what a killed engine left running. */
	static void endLeftover(Path pidFile) throws Exception {
		String[] parts = Files.readString(pidFile).split(" ");
		var process = ProcessHandle.of(Long.parseLong(parts[0]));
		// The number may belong to another program by now; the start time tells.
		if (process.isPresent() && started(process.get()) == Long.parseLong(parts[1]) && started(process.get()) != -1) {
			process.get().destroyForcibly();
			process.get().onExit().get(30, TimeUnit.SECONDS);
		}
	}

	private static long started(ProcessHandle process) {
		return process.info().startInstant().map(start -> start.toEpochMilli()).orElse(-1L);
	}

	@Override
	public void close() throws IOException {
		try {
			process.destroyForcibly().waitFor();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		try {
			Runtime.getRuntime().removeShutdownHook(kill);
		} catch (IllegalStateException e) {
			// Already shutting down.
		}
		Files.deleteIfExists(pidFile);
	}
}
