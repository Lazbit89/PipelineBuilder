package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;

@Getter
public class BuildLogMessage {
	private final @NotNull Long pipelineId;
	private final @NotNull String className;
	private final @NotNull String currentLineContent;
	private final @NotNull Integer lineNumber;
	private final boolean isError;
	private final String errorMessage;

	@Builder
	public BuildLogMessage(@NotNull Long pipelineId,
	                       @NotNull String className,
	                       @NotNull String currentLineContent,
	                       @NotNull Integer lineNumber,
	                       boolean isError,
	                       String errorMessage) {
		this.pipelineId = pipelineId;
		this.className = className;
		this.currentLineContent = currentLineContent;
		this.lineNumber = lineNumber;
		this.isError = isError;
		this.errorMessage = errorMessage;
	}
}
