package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;

@Getter
public class CacheClearResponseDto {
	private final @NotNull Long pipelineId;
	private final boolean isSuccess;
	private final @NotNull String message;
	private final boolean isRebuildTriggered;

	@Builder
	public CacheClearResponseDto(@NotNull Long pipelineId,
	                             boolean isSuccess,
	                             @NotNull String message,
	                             boolean isRebuildTriggered) {
		this.pipelineId = pipelineId;
		this.isSuccess = isSuccess;
		this.message = message;
		this.isRebuildTriggered = isRebuildTriggered;
	}
}
