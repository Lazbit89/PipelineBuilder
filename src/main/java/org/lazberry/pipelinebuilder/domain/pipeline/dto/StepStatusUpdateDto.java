package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;
import org.lazberry.pipelinebuilder.domain.pipeline.ProcessStep;
import org.lazberry.pipelinebuilder.settings.Icon;

@Getter
public class StepStatusUpdateDto {
	private final @NotNull Long pipelineId;
	private final @NotNull ProcessStep step;
	private final @NotNull Icon icon;
	private final @NotNull String statusMessage;
	private final @NotNull StepState state;

	public enum StepState {
		PENDING, IN_PROGRESS, SUCCESS, FAILED
	}

	@Builder
	public StepStatusUpdateDto(@NotNull Long pipelineId,
	                           @NotNull ProcessStep step,
	                           @NotNull Icon icon,
	                           @NotNull String statusMessage,
	                           @NotNull StepState state) {
		this.pipelineId = pipelineId;
		this.step = step;
		this.icon = icon;
		this.statusMessage = statusMessage;
		this.state = state;
	}
}
