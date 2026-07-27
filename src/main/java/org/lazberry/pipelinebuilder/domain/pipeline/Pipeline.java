package org.lazberry.pipelinebuilder.domain.pipeline;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy;
import org.lazberry.pipelinebuilder.domain.user.domain.User;

import java.time.LocalDateTime;

@Entity
@Table(name = "pipelines")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Pipeline {
	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@NotNull
	@Column(nullable = false)
	private String name;

	@NotNull
	@Column(nullable = false)
	private String repositoryUrl;

	@NotNull
	@Column(nullable = false)
	private String branch;

	@Column(name = "webhook_secret")
	private String webhookSecret;

	@Column(nullable = false)
	@Enumerated(EnumType.STRING)
	private BuildToolType buildToolType;

	@Column(nullable = false)
	@Enumerated(EnumType.STRING)
	private TransferStrategy transferStrategy;

	@Column(name = "local_move_path")
	private String localMovePath;

	/** Artifact filename chosen by the user each run (e.g. "XmasLegacy.jar") */
	@Column(name = "selected_artifact_name")
	private String selectedArtifactName;

	private Long selectedBuildNodeId;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "user_id", nullable = false)
	private @NotNull User user;

	@Column(name = "created_at")
	private LocalDateTime createdAt;

	@Builder
	public Pipeline(String name,
	                String repositoryUrl,
	                String branch,
	                String webhookSecret,
	                BuildToolType buildToolType,
	                TransferStrategy transferStrategy,
	                String localMovePath,
	                Long selectedBuildNodeId,
	                User user) {
		this.name = name;
		this.repositoryUrl = repositoryUrl;
		this.branch = branch;
		this.webhookSecret = webhookSecret;
		this.buildToolType = buildToolType;
		this.transferStrategy = transferStrategy;
		this.localMovePath = localMovePath;
		this.selectedBuildNodeId = selectedBuildNodeId;
		this.user = user;
		this.createdAt = LocalDateTime.now();
	}

	public void updateName(String name) {
		this.name = name;
	}

	public void updateSelectedArtifact(String artifactName) {
		this.selectedArtifactName = artifactName;
	}
}
