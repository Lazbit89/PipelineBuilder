package org.lazberry.pipelinebuilder.domain.pipeline.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.BuildCandidatesMessage;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.BuildLogMessage;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.SourceFileMessage;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.StepStatusUpdateDto;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BuildProgressPublisher {
	private final SimpMessagingTemplate messagingTemplate;

	public void publishStepStatus(Long pipelineId, StepStatusUpdateDto updateDto) {
		String destination = "/topic/pipeline/" + pipelineId + "/status";
		messagingTemplate.convertAndSend(destination, updateDto);
	}

	public void publishLiveLog(Long pipelineId, BuildLogMessage logMessage) {
		String destination = "/topic/pipeline/" + pipelineId + "/logs";
		messagingTemplate.convertAndSend(destination, logMessage);
	}

	/**
	 * Streams the content of a source file to the frontend code-viewer panel.
	 * Topic: /topic/pipeline/{id}/source
	 */
	public void publishSourceFile(Long pipelineId, SourceFileMessage msg) {
		String destination = "/topic/pipeline/" + pipelineId + "/source";
		messagingTemplate.convertAndSend(destination, msg);
	}

	/**
	 * Sends discovered artifact candidates to the frontend for user selection.
	 * Topic: /topic/pipeline/{id}/candidates
	 */
	public void publishBuildCandidates(Long pipelineId, BuildCandidatesMessage msg) {
		String destination = "/topic/pipeline/" + pipelineId + "/candidates";
		messagingTemplate.convertAndSend(destination, msg);
	}

	/**
	 * Reports a transfer-stage error to the frontend Split View.
	 * Topic: /topic/pipeline/{id}/error  (same as BuildErrorSplitViewDto channel)
	 */
	public void publishTransferError(Long pipelineId, String stepName, String errorMessage) {
		var errorPayload = java.util.Map.of(
				"pipelineId", pipelineId,
				"failedStep", stepName,
				"fullTerminalLog", errorMessage,
				"isTransferError", true,
				"fallbackDownloadUrl", "/api/v1/pipelines/" + pipelineId + "/artifacts/download"
		);
		String destination = "/topic/pipeline/" + pipelineId + "/error";
		messagingTemplate.convertAndSend(destination, errorPayload);
	}
}
