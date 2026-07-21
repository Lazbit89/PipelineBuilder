package org.lazberry.pipelinebuilder.domain.pipeline.service;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.ArtifactTransferResponseDto;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;
import org.lazberry.pipelinebuilder.domain.user.repository.PipelineStepRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;

@Service
@RequiredArgsConstructor
public class ArtifactTransferService {
	private final PipelineStepRepository pipelineStepRepository;

	@Transactional(readOnly = true)
	public ArtifactTransferResponseDto processArtifactTransfer(Long pipelineId, TransferStrategy strategy, String targetDeviceId) {
		Pipeline ignore = pipelineStepRepository.findById(pipelineId)
				.orElseThrow(() -> new IllegalArgumentException("Pipeline step not found with ID: " + pipelineId))
				.getPipeline();

		File workspaceDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);
		File artifactFile = findArtifactFile(workspaceDir);

		if (artifactFile == null || !artifactFile.exists())
			throw new IllegalStateException("Artifact file does not exist. Build the project first.");

		long fileSize = artifactFile.length();
		String fileName = artifactFile.getName();

		return switch (strategy) {
			case BLUETOOTH_P2P -> {
				String targetDevice = (targetDeviceId != null) ? targetDeviceId : "Nearby_Device_Auto_Matched";
				yield ArtifactTransferResponseDto.builder()
						.pipelineId(pipelineId)
						.artifactName(fileName)
						.fileSizeByte(fileSize)
						.strategy(TransferStrategy.BLUETOOTH_P2P)
						.p2pDeviceId(targetDevice)
						.isTransferCompleted(true)
						.build();
			}
			case NETWORK -> {
				String networkUrl = "http://192.168.0.100:8080/api/v1/pipelines/" + pipelineId + "/artifacts/download";
				yield ArtifactTransferResponseDto.builder()
						.pipelineId(pipelineId)
						.artifactName(fileName)
						.fileSizeByte(fileSize)
						.strategy(TransferStrategy.NETWORK)
						.downloadUrl(networkUrl)
						.isTransferCompleted(true)
						.build();
			}
			default -> {
				String directUrl = "/api/v1/pipelines/" + pipelineId + "/artifacts/download";
				yield ArtifactTransferResponseDto.builder()
						.pipelineId(pipelineId)
						.artifactName(fileName)
						.fileSizeByte(fileSize)
						.strategy(TransferStrategy.LOCAL)
						.downloadUrl(directUrl)
						.isTransferCompleted(true)
						.build();
			}
		};
	}

	public File getArtifactFileForDownload(Long pipelineId) {
		File workspaceDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);
		return findArtifactFile(workspaceDir);
	}

	private @Nullable File findArtifactFile(@NotNull File workspaceDir) {
		if (!workspaceDir.exists()) return null;
		File[] files = workspaceDir.listFiles((dir, name) ->
				name.endsWith(".apk") || name.endsWith(".aab") || name.endsWith(".ipa") || name.endsWith(".zip"));

		if (files != null && files.length > 0) return files[0];
		return null;
	}
}
