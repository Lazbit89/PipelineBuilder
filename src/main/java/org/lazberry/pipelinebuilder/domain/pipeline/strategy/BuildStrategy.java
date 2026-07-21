package org.lazberry.pipelinebuilder.domain.pipeline.strategy;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;

import java.io.File;

public interface BuildStrategy {
	@NotNull BuildToolType getSupportedType();
	@NotNull String getBuildCommand();
	@NotNull String getCleanCommand();
	@Nullable File findArtifact(@NotNull File workingDir);
}
