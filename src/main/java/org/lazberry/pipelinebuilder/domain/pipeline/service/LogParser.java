package org.lazberry.pipelinebuilder.domain.pipeline.service;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LogParser {
	private static final Pattern KOTLIN_ERROR_PATTERN = Pattern.compile("e:\\s+.*[/\\\\]([^/\\\\]+\\.(?:kt|java)):\\s*\\((\\d+),\\s*\\d+\\):\\s*(.*)");

	@Getter
	public static class ParsedError {
		private final @NotNull String fileName;
		private final int lineNumber;
		private final @NotNull String message;

		public ParsedError(@NotNull String fileName, int lineNumber, @NotNull String message) {
			this.fileName = fileName;
			this.lineNumber = lineNumber;
			this.message = message;
		}
	}

	public @Nullable ParsedError parseErrorLine(@NotNull String logLine) {
		Matcher matcher = KOTLIN_ERROR_PATTERN.matcher(logLine);
		if (matcher.find()) {
			String fileName = matcher.group(1);
			int lineNumber = Integer.parseInt(matcher.group(2));
			String message = matcher.group(3);
			return new ParsedError(fileName, lineNumber, message);
		}
		return null;
	}
}
