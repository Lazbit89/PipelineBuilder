package org.lazberry.pipelinebuilder.domain.pipeline.dto;

import jakarta.annotation.Nullable;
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
	private final @Nullable String downloadUrl;
	private final @Nullable String p2pDeviceId;
	private final @Nullable String p2pSessionToken;
	private final boolean isTransferCompleted;

	/** Remote path where the artifact was delivered (SFTP/Network) */
	private final @Nullable String remoteTargetPath;

	/** Populated when transfer fails — user-friendly error reason */
	private final @Nullable String transferErrorReason;

	/** Always-available local fallback download URL (used when remote transfer fails) */
	private final @Nullable String fallbackDownloadUrl;

	@Builder
	public ArtifactTransferResponseDto(@NotNull Long pipelineId,
	                                   @NotNull String artifactName,
	                                   long fileSizeByte,
	                                   @NotNull TransferStrategy strategy,
	                                   @Nullable String downloadUrl,
	                                   @Nullable String p2pDeviceId,
	                                   @Nullable String p2pSessionToken,
	                                   boolean isTransferCompleted,
	                                   @Nullable String remoteTargetPath,
	                                   @Nullable String transferErrorReason,
	                                   @Nullable String fallbackDownloadUrl) {
		this.pipelineId = pipelineId;
		this.artifactName = artifactName;
		this.fileSizeByte = fileSizeByte;
		this.strategy = strategy;
		this.downloadUrl = downloadUrl;
		this.p2pDeviceId = p2pDeviceId;
		this.p2pSessionToken = p2pSessionToken;
		this.isTransferCompleted = isTransferCompleted;
		this.remoteTargetPath = remoteTargetPath;
		this.transferErrorReason = transferErrorReason;
		this.fallbackDownloadUrl = fallbackDownloadUrl;
	}
}
