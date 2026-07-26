package org.lazberry.pipelinebuilder.domain.pipeline.service;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LogParser {
	private static final List<Pattern> ERROR_PATTERNS = List.of(
			Pattern.compile("^e:\\s+(.+?\\.(?:kt|kts|java)):\\s*\\((\\d+),\\s*\\d+\\):\\s*(.*)$"),
			Pattern.compile("^e:\\s+(.+?\\.(?:kt|kts|java)):(\\d+):\\d+:?\\s*(.*)$"),
			Pattern.compile("^(.+?\\.java):(\\d+):\\s*error:\\s*(.*)$", Pattern.CASE_INSENSITIVE)
	);

	@Getter
	public static class ParsedError {
		private final @NotNull String fileName;
		private final @NotNull String filePath;
		private final int lineNumber;
		private final @NotNull String message;

		public ParsedError(@NotNull String filePath, int lineNumber, @NotNull String message) {
			this.filePath = filePath;
			this.fileName = extractFileName(filePath);
			this.lineNumber = lineNumber;
			this.message = message;
		}

		private static @NotNull String extractFileName(@NotNull String filePath) {
			String normalized = filePath.replace('\\', '/');
			int slash = normalized.lastIndexOf('/');
			return slash >= 0 ? normalized.substring(slash + 1) : normalized;
		}
	}

	public @Nullable ParsedError parseErrorLine(@NotNull String logLine) {
		for (Pattern pattern : ERROR_PATTERNS) {
			Matcher matcher = pattern.matcher(logLine);
			if (matcher.find()) {
				String filePath = normalizePath(matcher.group(1));
				int lineNumber = Integer.parseInt(matcher.group(2));
				String message = matcher.group(3);
				return new ParsedError(filePath, lineNumber, message);
			}
		}
		return null;
	}

	private @NotNull String normalizePath(@NotNull String rawPath) {
		String path = rawPath.trim();
		if (path.startsWith("file:")) {
			try {
				return Path.of(URI.create(path)).toString();
			} catch (Exception ignored) {
				return path.replaceFirst("^file:/+", "");
			}
		}
		return path;
	}
}
