package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;

@Getter
public class ArtifactTransferResponseDto {
	private final @NotNull Long pipelineId;
	private final @NotNull String artifactName;
	private final long fileSizeByte;
	private final @NotNull TransferStrategy strategy;
	private final String downloadUrl;
	private final String p2pDeviceId;
	private final boolean isTransferCompleted;

	@Builder
	public ArtifactTransferResponseDto(@NotNull Long pipelineId,
	                                   @NotNull String artifactName,
	                                   long fileSizeByte,
	                                   @NotNull TransferStrategy strategy,
	                                   String downloadUrl,
	                                   String p2pDeviceId,
	                                   boolean isTransferCompleted) {
		this.pipelineId = pipelineId;
		this.artifactName = artifactName;
		this.fileSizeByte = fileSizeByte;
		this.strategy = strategy;
		this.downloadUrl = downloadUrl;
		this.p2pDeviceId = p2pDeviceId;
		this.isTransferCompleted = isTransferCompleted;
	}
}
