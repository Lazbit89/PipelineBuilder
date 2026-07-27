package org.lazberry.pipelinebuilder.domain.pipeline.service;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.ArtifactTransferResponseDto;
import org.lazberry.pipelinebuilder.domain.pipeline.repository.PipelineRepository;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ArtifactTransferService {
	private static final List<String> ARTIFACT_EXTENSIONS = List.of(".jar", ".apk", ".aab", ".ipa", ".zip");

	private final PipelineRepository pipelineRepository;

	@Transactional(readOnly = true)
	public ArtifactTransferResponseDto processArtifactTransfer(Long pipelineId, TransferStrategy strategy, String targetDeviceId) {
		Pipeline pipeline = pipelineRepository.findById(pipelineId)
				.orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId));

		File workspaceDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);
		File artifactFile = findArtifactFile(workspaceDir, pipeline.getSelectedArtifactName());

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
				if (pipeline.getLocalMovePath() != null && !pipeline.getLocalMovePath().isBlank()) {
					File copiedFile = copyArtifactToLocalDestination(artifactFile, pipeline.getLocalMovePath());
					directUrl = copiedFile.toURI().toString();
				}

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

	/**
	 * Persists the user-chosen artifact name to the Pipeline entity so that
	 * subsequent transfer steps can locate the correct file.
	 */
	@Transactional
	public void persistArtifactSelection(Long pipelineId, String artifactName) {
		pipelineRepository.findById(pipelineId).ifPresent(p -> {
			p.updateSelectedArtifact(artifactName);
			pipelineRepository.save(p);
		});
	}

	private @Nullable File findArtifactFile(@NotNull File workspaceDir) {
		return findArtifactFile(workspaceDir, null);
	}

	private @Nullable File findArtifactFile(@NotNull File workspaceDir, @Nullable String preferredName) {
		if (!workspaceDir.exists()) return null;

		try (var paths = Files.walk(workspaceDir.toPath())) {
			List<java.nio.file.Path> allCandidates = paths
					.filter(Files::isRegularFile)
					.filter(p -> isArtifactName(p.getFileName().toString()))
					.collect(java.util.stream.Collectors.toList());

			// If user has selected a specific artifact, find it by name first
			if (preferredName != null && !preferredName.isBlank()) {
				String preferred = preferredName.contains("/")
						? preferredName.substring(preferredName.lastIndexOf('/') + 1)
						: preferredName;
				for (java.nio.file.Path p : allCandidates) {
					if (p.getFileName().toString().equalsIgnoreCase(preferred)) {
						return p.toFile();
					}
				}
			}

			// Fallback: most recently modified artifact
			return allCandidates.stream()
					.map(java.nio.file.Path::toFile)
					.max(Comparator.comparingLong(File::lastModified))
					.orElse(null);
		} catch (IOException e) {
			return null;
		}
	}

	private boolean isArtifactName(String name) {
		String lower = name.toLowerCase();
		return ARTIFACT_EXTENSIONS.stream().anyMatch(lower::endsWith)
				&& !lower.endsWith("-sources.jar")
				&& !lower.endsWith("-javadoc.jar");
	}

	private File copyArtifactToLocalDestination(File artifactFile, String destinationPath) {
		try {
			File destinationDir = new File(destinationPath);
			Files.createDirectories(destinationDir.toPath());

			File targetFile = new File(destinationDir, artifactFile.getName());
			Files.copy(artifactFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
			return targetFile;
		} catch (IOException e) {
			throw new IllegalStateException("Failed to copy artifact to local destination: " + e.getMessage(), e);
		}
	}
}
