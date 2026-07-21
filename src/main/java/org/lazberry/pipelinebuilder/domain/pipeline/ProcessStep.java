package org.lazberry.pipelinebuilder.domain.pipeline;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
public enum ProcessStep {
	FIND_BUILD("Finding build file.."),
	FETCH_SOURCE("Fetching source file..."),
	PARSE_BUILD_SCRIPT("Parsing build script..."),
	COMPILE("Compiling build..."),
	BUILD("Building actual file.."),
	TRANSFER_ARTIFACT("Transferring artifact..."),
	RELOAD("Reloading..."),

	FLUTTER_PUB("Getting Flutter Pub.."),
	BUILD_MOBILE("Building mobile Result..."),;

	private final @NotNull String stepName;

	ProcessStep(@NotNull String stepName) {
		this.stepName = stepName;
	}
}
