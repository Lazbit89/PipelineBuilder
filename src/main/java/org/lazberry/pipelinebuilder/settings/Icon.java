package org.lazberry.pipelinebuilder.settings;

import jakarta.validation.constraints.NotNull;

import java.util.concurrent.ThreadLocalRandom;

public enum Icon {

	//Basic infra icon
	LOADING("loading..", "Waiting for chicken", "Looking for repairman..", "Waiting for my love.."),
	SUCCESS("Well done!", "Chicken delivered!", "Knock knock!", "Success", "Successful build"),
	ERROR("Nah, something went wrong!", "Chicken delivered to wrong place!", "wops!"),
	WARN("Not perfect, but not bad.", "Not bad."),

	//Actual logic icon
	FINDING_BUILD,
	GIT_BRANCH,
	CODE_BOX,
	COMPILE,
	BUILD,
	TRANSFER,
	RELOAD,
	FLUTTER;

	private final @NotNull String[] displayName;
	private final @NotNull ThreadLocalRandom random = ThreadLocalRandom.current();

	Icon(@NotNull String @NotNull... displayName) {
		this.displayName = displayName;
	}

	public @NotNull String getRandomDisplayName() {
		return displayName[random.nextInt(displayName.length)];
	}
}
