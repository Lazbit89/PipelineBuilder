package org.lazberry.pipelinebuilder;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.experimental.UtilityClass;

@UtilityClass
public final class SystemSettings {
	private final @Getter @NotNull String projectName = "PipeLine Builder";
	private final @Getter @NotNull String logPrefix = "[PB]";
	private final @Getter @NotNull String projectVersion = "0.0.1_beta";
	private final @Getter @NotNull String projectAuthor = "lazberry89";
}
