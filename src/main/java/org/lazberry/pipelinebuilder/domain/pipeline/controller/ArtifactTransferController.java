package org.lazberry.pipelinebuilder.domain.pipeline.controller;

import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.ArtifactTransferResponseDto;
import org.lazberry.pipelinebuilder.domain.pipeline.service.ArtifactTransferService;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.File;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class ArtifactTransferController {
	private final ArtifactTransferService artifactTransferService;

	@PostMapping("/{pipelineId}/artifacts/transfer")
	public ResponseEntity<@NotNull ArtifactTransferResponseDto> requestTransfer(
			@PathVariable Long pipelineId,
			@RequestParam TransferStrategy strategy,
			@RequestParam(required = false) String targetDeviceId) {

		ArtifactTransferResponseDto response = artifactTransferService.processArtifactTransfer(pipelineId, strategy, targetDeviceId);
		return ResponseEntity.ok(response);
	}

	@GetMapping("/{pipelineId}/artifacts/download")
	public ResponseEntity<@NotNull Resource> downloadArtifact(@PathVariable Long pipelineId) {
		File file = artifactTransferService.getArtifactFileForDownload(pipelineId);

		if (file == null || !file.exists()) {
			return ResponseEntity.notFound().build();
		}

		Resource resource = new FileSystemResource(file);
		return ResponseEntity.ok()
				.contentType(MediaType.APPLICATION_OCTET_STREAM)
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.getName() + "\"")
				.body(resource);
	}
}
