package org.lazberry.pipelinebuilder.domain.pipeline.service;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Component
public class ProcessRunner {

	public boolean executeCommand(File workingDir, String command, long timeoutMinutes, Consumer<String> logConsumer) {
		try {
			ProcessBuilder processBuilder = new ProcessBuilder();
			boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");

			if (isWindows) processBuilder.command("cmd.exe", "/c", command);
			else processBuilder.command("bash", "-c", command);

			// Ensure JAVA_HOME is passed if system property java.home exists
			String javaHome = System.getProperty("java.home");
			if (javaHome != null && !javaHome.isBlank()) {
				processBuilder.environment().put("JAVA_HOME", javaHome);
			}

			processBuilder.directory(workingDir);
			processBuilder.redirectErrorStream(true);

			Process process = processBuilder.start();
			Thread outputReader = new Thread(() -> {
				try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
					String line;
					while ((line = reader.readLine()) != null) {
						logConsumer.accept(line);
					}
				} catch (Exception ignored) {
				}
			}, "process-output-reader");
			outputReader.setDaemon(true);
			outputReader.start();

			boolean finished = false;
			long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(timeoutMinutes);
			while (!finished) {
				if (Thread.currentThread().isInterrupted()) {
					destroyProcessTree(process);
					logConsumer.accept("ERROR: Build execution was cancelled by user.");
					joinOutputReader(outputReader);
					return false;
				}

				long remainingNanos = deadline - System.nanoTime();
				if (remainingNanos <= 0) break;

				long waitMillis = Math.max(1, Math.min(500, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
				try {
					finished = process.waitFor(waitMillis, TimeUnit.MILLISECONDS);
				} catch (InterruptedException ie) {
					destroyProcessTree(process);
					Thread.currentThread().interrupt();
					logConsumer.accept("ERROR: Build execution was interrupted and cancelled.");
					joinOutputReader(outputReader);
					return false;
				}
			}

			if (!finished) {
				destroyProcessTree(process);
				logConsumer.accept("ERROR: Build timed out after " + timeoutMinutes + " minutes and was forcibly terminated.");
				joinOutputReader(outputReader);
				return false;
			}

			joinOutputReader(outputReader);
			return process.exitValue() == 0;

		} catch (Exception e) {
			logConsumer.accept("ERROR: Process execution failed - " + e.getMessage());
			return false;
		}
	}

	private void joinOutputReader(Thread outputReader) {
		try {
			outputReader.join(1000);
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
		}
	}

	private void destroyProcessTree(Process process) {
		process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
		process.destroyForcibly();
	}
}
