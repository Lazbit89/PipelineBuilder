package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;
import org.lazberry.pipelinebuilder.domain.pipeline.ProcessStep;

import java.util.List;

@Getter
public class BuildErrorSplitViewDto {
	private final @NotNull Long pipelineId;
	private final @NotNull ProcessStep failedStep;
	private final @NotNull String failedClassName;
	private final @NotNull Integer errorLineNumber;
	private final @NotNull List<String> codeSnippet;
	private final @NotNull String fullTerminalLog;
	private final boolean isUltraProUser;
	private final String aiAnalysisPreview;

	@Builder
	public BuildErrorSplitViewDto(@NotNull Long pipelineId,
	                              @NotNull ProcessStep failedStep,
	                              @NotNull String failedClassName,
	                              @NotNull Integer errorLineNumber,
	                              @NotNull List<String> codeSnippet,
	                              @NotNull String fullTerminalLog,
	                              boolean isUltraProUser,
	                              String aiAnalysisPreview) {
		this.pipelineId = pipelineId;
		this.failedStep = failedStep;
		this.failedClassName = failedClassName;
		this.errorLineNumber = errorLineNumber;
		this.codeSnippet = codeSnippet;
		this.fullTerminalLog = fullTerminalLog;
		this.isUltraProUser = isUltraProUser;
		this.aiAnalysisPreview = aiAnalysisPreview;
	}
}
