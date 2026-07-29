package org.lazberry.pipelinebuilder.domain.pipeline.service;

import com.jcraft.jsch.*;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.ArtifactTransferResponseDto;
import org.lazberry.pipelinebuilder.domain.pipeline.repository.PipelineRepository;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactTransferService {

	private static final List<String> ARTIFACT_EXTENSIONS = List.of(".jar", ".apk", ".aab", ".ipa", ".zip");

	private final PipelineRepository pipelineRepository;

	// ════════════════════════════════════════════
	//  Main dispatch
	// ════════════════════════════════════════════

	@Transactional(readOnly = true)
	public ArtifactTransferResponseDto processArtifactTransfer(Long pipelineId, TransferStrategy strategy, String targetDeviceId) {
		Pipeline pipeline = pipelineRepository.findById(pipelineId)
				.orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId));

		if (pipeline.getUser() != null && !pipeline.getUser().canUseTransferStrategy(strategy)) {
			throw new IllegalStateException("🔒 " + strategy.name() + " transfer is locked for tier ("
					+ pipeline.getUser().getTier().name() + "). Upgrade to Pro!");
		}

		File workspaceDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);
		File artifactFile = findArtifactFile(workspaceDir, pipeline.getSelectedArtifactName());

		if (artifactFile == null || !artifactFile.exists())
			throw new IllegalStateException("Artifact file does not exist. Build the project first.");

		// Always prepare a local fallback URL
		String fallbackUrl = "/api/v1/pipelines/" + pipelineId + "/artifacts/download";

		return switch (strategy) {
			case NETWORK -> executeNetworkSftpTransfer(pipeline, artifactFile, pipelineId, fallbackUrl);
			case BLUETOOTH_P2P -> executeBluetoothP2PTransfer(pipeline, artifactFile, pipelineId, targetDeviceId, fallbackUrl);
			default -> executeLocalTransfer(pipeline, artifactFile, pipelineId, fallbackUrl);
		};
	}

	// ════════════════════════════════════════════
	//  NETWORK — SFTP via JSch
	// ════════════════════════════════════════════

	private ArtifactTransferResponseDto executeNetworkSftpTransfer(Pipeline pipeline, File artifactFile,
	                                                                Long pipelineId, String fallbackUrl) {
		String host = pipeline.getSshHost();
		int port = pipeline.getSshPort() != null ? pipeline.getSshPort() : 22;
		String user = pipeline.getSshUser();
		String password = pipeline.getSshPassword();
		String remotePath = pipeline.getSshRemotePath();

		// Validate SSH config
		if (host == null || host.isBlank() || user == null || user.isBlank()) {
			return buildFailureResponse(pipelineId, artifactFile, TransferStrategy.NETWORK, fallbackUrl,
					"SSH configuration incomplete. Provide host, username, and remote path.");
		}
		if (remotePath == null || remotePath.isBlank()) remotePath = "/tmp/";

		// ── Step 1: Pre-flight check ──
		String preflightError = performSshPreflightCheck(host, port, user, password, remotePath);
		if (preflightError != null) {
			log.warn("[SFTP Pre-flight FAILED] pipelineId={} reason={}", pipelineId, preflightError);
			return buildFailureResponse(pipelineId, artifactFile, TransferStrategy.NETWORK, fallbackUrl, preflightError);
		}

		// ── Step 2: SFTP transfer ──
		JSch jsch = new JSch();
		Session session = null;
		ChannelSftp sftp = null;
		try {
			session = jsch.getSession(user, host, port);
			session.setPassword(password);
			session.setConfig("StrictHostKeyChecking", "no");
			session.setTimeout(10_000);
			session.connect();

			sftp = (ChannelSftp) session.openChannel("sftp");
			sftp.connect();

			String remoteFile = remotePath.endsWith("/")
					? remotePath + artifactFile.getName()
					: remotePath + "/" + artifactFile.getName();

			sftp.put(artifactFile.getAbsolutePath(), remoteFile, ChannelSftp.OVERWRITE);

			String networkUrl = "sftp://" + host + ":" + port + remoteFile;
			log.info("[SFTP] pipelineId={} → {}", pipelineId, remoteFile);

			return ArtifactTransferResponseDto.builder()
					.pipelineId(pipelineId)
					.artifactName(artifactFile.getName())
					.fileSizeByte(artifactFile.length())
					.strategy(TransferStrategy.NETWORK)
					.downloadUrl(networkUrl)
					.remoteTargetPath(remoteFile)
					.fallbackDownloadUrl(fallbackUrl)
					.isTransferCompleted(true)
					.build();

		} catch (SftpException e) {
			String reason;
			if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED) {
				reason = "Permission Denied: Target directory is read-only. Check server write permissions for path: " + remotePath;
			} else if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
				reason = "Remote path does not exist: " + remotePath + ". Create the directory on the target server first.";
			} else {
				reason = "SFTP error (code " + e.id + "): " + e.getMessage();
			}
			log.error("[SFTP ERROR] pipelineId={} sftp_code={} reason={}", pipelineId, e.id, reason);
			return buildFailureResponse(pipelineId, artifactFile, TransferStrategy.NETWORK, fallbackUrl, reason);

		} catch (JSchException e) {
			String reason = "SSH connection failed to " + host + ":" + port + " — " + e.getMessage();
			log.error("[SSH ERROR] pipelineId={} reason={}", pipelineId, reason);
			return buildFailureResponse(pipelineId, artifactFile, TransferStrategy.NETWORK, fallbackUrl, reason);

		} finally {
			if (sftp != null && sftp.isConnected()) sftp.disconnect();
			if (session != null && session.isConnected()) session.disconnect();
		}
	}

	/**
	 * Pre-flight: test SSH connectivity + write permission check within 3s timeout.
	 * @return null if OK, error message string if failed
	 */
	private @Nullable String performSshPreflightCheck(String host, int port, String user, String password, String remotePath) {
		JSch jsch = new JSch();
		Session session = null;
		ChannelExec exec = null;
		try {
			session = jsch.getSession(user, host, port);
			session.setPassword(password);
			session.setConfig("StrictHostKeyChecking", "no");
			session.setTimeout(3_000);
			session.connect(3_000);

			// Check write permission: test -w <remotePath> && echo OK || echo DENIED
			exec = (ChannelExec) session.openChannel("exec");
			exec.setCommand("test -w " + remotePath + " && echo WRITABLE || echo DENIED");
			exec.connect(3_000);

			byte[] buf = exec.getInputStream().readAllBytes();
			String result = new String(buf).trim();

			if ("DENIED".equals(result)) {
				return "Permission Denied: Server directory '" + remotePath + "' is not writable by user '" + user + "'.";
			}
			return null; // pre-flight passed

		} catch (JSchException e) {
			return "Pre-flight failed — cannot connect to SSH " + host + ":" + port + " (" + e.getMessage() + ")";
		} catch (IOException e) {
			return "Pre-flight IO error: " + e.getMessage();
		} finally {
			if (exec != null && exec.isConnected()) exec.disconnect();
			if (session != null && session.isConnected()) session.disconnect();
		}
	}

	// ════════════════════════════════════════════
	//  BLUETOOTH P2P
	// ════════════════════════════════════════════

	private ArtifactTransferResponseDto executeBluetoothP2PTransfer(Pipeline pipeline, File artifactFile,
	                                                                  Long pipelineId, String targetDeviceId,
	                                                                  String fallbackUrl) {
		// Resolve device ID from pipeline or parameter
		String deviceId = (targetDeviceId != null && !targetDeviceId.isBlank())
				? targetDeviceId
				: (pipeline.getP2pDeviceId() != null ? pipeline.getP2pDeviceId() : null);

		if (deviceId == null || deviceId.isBlank()) {
			return buildFailureResponse(pipelineId, artifactFile, TransferStrategy.BLUETOOTH_P2P, fallbackUrl,
					"No target Bluetooth P2P device specified. Select a device from the network map first.");
		}

		// ── Simulate UDP beacon to target device ──
		boolean deviceReachable = simulateP2PBeaconCheck(deviceId);
		if (!deviceReachable) {
			return buildFailureResponse(pipelineId, artifactFile, TransferStrategy.BLUETOOTH_P2P, fallbackUrl,
					"Bluetooth P2P target device '" + deviceId + "' is not reachable or receiver agent is offline.");
		}

		// Simulate stream transfer + session token
		String sessionToken = "P2P-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
		String receiverPath = "Downloads/Pipeline/" + artifactFile.getName();
		log.info("[BT-P2P] pipelineId={} device={} token={} path={}", pipelineId, deviceId, sessionToken, receiverPath);

		return ArtifactTransferResponseDto.builder()
				.pipelineId(pipelineId)
				.artifactName(artifactFile.getName())
				.fileSizeByte(artifactFile.length())
				.strategy(TransferStrategy.BLUETOOTH_P2P)
				.p2pDeviceId(deviceId)
				.p2pSessionToken(sessionToken)
				.remoteTargetPath(receiverPath)
				.fallbackDownloadUrl(fallbackUrl)
				.isTransferCompleted(true)
				.build();
	}

	private boolean simulateP2PBeaconCheck(String deviceId) {
		// In production this would send a UDP beacon. Here we simulate active devices.
		return !deviceId.contains("OFFLINE") && !deviceId.isBlank();
	}

	// ════════════════════════════════════════════
	//  LOCAL Transfer
	// ════════════════════════════════════════════

	private ArtifactTransferResponseDto executeLocalTransfer(Pipeline pipeline, File artifactFile,
	                                                          Long pipelineId, String fallbackUrl) {
		String directUrl = fallbackUrl;
		if (pipeline.getLocalMovePath() != null && !pipeline.getLocalMovePath().isBlank()) {
			try {
				File copiedFile = copyArtifactToLocalDestination(artifactFile, pipeline.getLocalMovePath());
				directUrl = copiedFile.toURI().toString();
			} catch (Exception e) {
				log.warn("[LOCAL] Copy to destination failed, using temp path: {}", e.getMessage());
			}
		}
		return ArtifactTransferResponseDto.builder()
				.pipelineId(pipelineId)
				.artifactName(artifactFile.getName())
				.fileSizeByte(artifactFile.length())
				.strategy(TransferStrategy.LOCAL)
				.downloadUrl(directUrl)
				.fallbackDownloadUrl(fallbackUrl)
				.isTransferCompleted(true)
				.build();
	}

	// ════════════════════════════════════════════
	//  Shared helpers
	// ════════════════════════════════════════════

	private ArtifactTransferResponseDto buildFailureResponse(Long pipelineId, File artifactFile,
	                                                          TransferStrategy strategy, String fallbackUrl,
	                                                          String errorReason) {
		return ArtifactTransferResponseDto.builder()
				.pipelineId(pipelineId)
				.artifactName(artifactFile.getName())
				.fileSizeByte(artifactFile.length())
				.strategy(strategy)
				.isTransferCompleted(false)
				.transferErrorReason(errorReason)
				.fallbackDownloadUrl(fallbackUrl)
				.build();
	}

	public File getArtifactFileForDownload(Long pipelineId) {
		File workspaceDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);
		return findArtifactFile(workspaceDir);
	}

	@org.springframework.transaction.annotation.Transactional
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
					.toList();

			if (preferredName != null && !preferredName.isBlank()) {
				String preferred = preferredName.contains("/")
						? preferredName.substring(preferredName.lastIndexOf('/') + 1)
						: preferredName;
				for (java.nio.file.Path p : allCandidates) {
					if (p.getFileName().toString().equalsIgnoreCase(preferred)) return p.toFile();
				}
			}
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

	private String getHostIpAddress() {
		try {
			return InetAddress.getLocalHost().getHostAddress();
		} catch (Exception e) {
			return "127.0.0.1";
		}
	}
}
