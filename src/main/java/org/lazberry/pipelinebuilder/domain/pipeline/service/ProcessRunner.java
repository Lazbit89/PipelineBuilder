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

			processBuilder.directory(workingDir);
			processBuilder.redirectErrorStream(true);

			Process process = processBuilder.start();

			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				String line;
				while ((line = reader.readLine()) != null) {
					if (Thread.currentThread().isInterrupted()) {
						process.destroyForcibly();
						logConsumer.accept("ERROR: Build execution was cancelled by user.");
						return false;
					}
					logConsumer.accept(line);
				}
			}

			boolean finished = false;
			try {
				finished = process.waitFor(timeoutMinutes, TimeUnit.MINUTES);
			} catch (InterruptedException ie) {
				process.destroyForcibly();
				Thread.currentThread().interrupt();
				logConsumer.accept("ERROR: Build execution was interrupted and cancelled.");
				return false;
			}

			if (!finished) {
				process.destroyForcibly();
				logConsumer.accept("ERROR: Build timed out after " + timeoutMinutes + " minutes and was forcibly terminated.");
				return false;
			}

			return process.exitValue() == 0;

		} catch (Exception e) {
			logConsumer.accept("ERROR: Process execution failed - " + e.getMessage());
			return false;
		}
	}
}
