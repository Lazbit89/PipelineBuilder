package org.lazberry.pipelinebuilder.domain.user.controller;

import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.AiErrorFixResponseDto;
import org.lazberry.pipelinebuilder.domain.pipeline.service.AiErrorAnalysisService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineAiController {
	private final AiErrorAnalysisService aiErrorAnalysisService;

	/**
	 * Ultra Pro 전용 AI 에러 분석 및 Fix 코드 생성 API
	 */
	@PostMapping("/{pipelineId}/ai-fix")
	public ResponseEntity<@org.jetbrains.annotations.NotNull @NotNull AiErrorFixResponseDto> requestAiFix(
			@PathVariable Long pipelineId,
			@RequestParam String className,
			@RequestParam int lineNumber,
			@RequestParam String rawLog,
			@RequestBody(required = false) List<String> codeSnippet) {

		List<String> snippet = (codeSnippet != null) ? codeSnippet : List.of();
		AiErrorFixResponseDto response = aiErrorAnalysisService.analyzeAndGenerateFix(
				pipelineId, className, lineNumber, rawLog, snippet
		);

		return ResponseEntity.ok(response);
	}
}
