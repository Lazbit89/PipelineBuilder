package org.lazberry.pipelinebuilder.domain.pipeline.service;

import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.ProcessStep;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.BuildErrorSplitViewDto;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.StepStatusUpdateDto;
import org.lazberry.pipelinebuilder.domain.user.access.Tier;
import org.lazberry.pipelinebuilder.settings.Icon;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class PipelineExecutionService {
	private final @NotNull SimpMessagingTemplate messagingTemplate;
	private final org.lazberry.pipelinebuilder.domain.user.repository.UserRepository userRepository;

	public void handleBuildError(Pipeline pipeline,
	                             ProcessStep failedStep,
	                             String className,
	                             int errorLine,
	                             List<String> codeContext,
	                             String rawLog) {

		Long pipelineId = pipeline.getId();
		Long userId = pipeline.getUser().getId();
		org.lazberry.pipelinebuilder.domain.user.domain.User user = userRepository.findById(userId)
				.orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));
		boolean isUltraPro = user.getTier() == Tier.UltimatePro;

		StepStatusUpdateDto failedStatus = StepStatusUpdateDto.builder()
				.pipelineId(pipelineId)
				.step(failedStep)
				.icon(Icon.ERROR)
				.statusMessage(Icon.ERROR.getRandomDisplayName())
				.state(StepStatusUpdateDto.StepState.FAILED)
				.build();

		messagingTemplate.convertAndSend("/topic/pipeline/" + pipelineId + "/status", failedStatus);

		BuildErrorSplitViewDto errorSplitViewData = BuildErrorSplitViewDto.builder()
				.pipelineId(pipelineId)
				.failedStep(failedStep)
				.failedClassName(className)
				.errorLineNumber(errorLine)
				.codeSnippet(codeContext)
				.fullTerminalLog(rawLog)
				.isUltraProUser(isUltraPro)
				.aiAnalysisPreview(isUltraPro ? "AI analyzing the stacktrace..." : "Upgrade to Ultra Pro for AI Fix recommendations!")
				.build();

		messagingTemplate.convertAndSend("/topic/pipeline/" + pipelineId + "/error", errorSplitViewData);
	}
}
