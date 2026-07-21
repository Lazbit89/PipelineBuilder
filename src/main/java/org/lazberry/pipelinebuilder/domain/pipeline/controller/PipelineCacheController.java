package org.lazberry.pipelinebuilder.domain.pipeline.controller;

import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.CacheClearResponseDto;
import org.lazberry.pipelinebuilder.domain.pipeline.service.PipelineCacheService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineCacheController {
	private final PipelineCacheService pipelineCacheService;

	@PostMapping("/{pipelineId}/clear-cache")
	public ResponseEntity<@NotNull CacheClearResponseDto> clearCache(
			@PathVariable Long pipelineId,
			@RequestParam(defaultValue = "true") boolean rebuild) {

		CacheClearResponseDto response = pipelineCacheService.clearCacheAndRebuild(pipelineId, rebuild);
		return ResponseEntity.ok(response);
	}
}
