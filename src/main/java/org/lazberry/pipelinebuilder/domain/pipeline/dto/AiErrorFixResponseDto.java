package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;

@Getter
public class AiErrorFixResponseDto {
	private final @NotNull Long pipelineId;
	private final @NotNull String failedClassName;
	private final @NotNull Integer errorLineNumber;
	private final @NotNull String rootCauseAnalysis;
	private final @NotNull String suggestedFixCode;
	private final boolean isUltraProAuthorized;

	@Builder
	public AiErrorFixResponseDto(@NotNull Long pipelineId,
	                             @NotNull String failedClassName,
	                             @NotNull Integer errorLineNumber,
	                             @NotNull String rootCauseAnalysis,
	                             @NotNull String suggestedFixCode,
	                             boolean isUltraProAuthorized) {
		this.pipelineId = pipelineId;
		this.failedClassName = failedClassName;
		this.errorLineNumber = errorLineNumber;
		this.rootCauseAnalysis = rootCauseAnalysis;
		this.suggestedFixCode = suggestedFixCode;
		this.isUltraProAuthorized = isUltraProAuthorized;
	}
}
