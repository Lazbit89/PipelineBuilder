package org.lazberry.pipelinebuilder.domain.user.domain;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.lazberry.pipelinebuilder.domain.user.access.Tier;

@Getter
public enum BuildToolType {
	GRADLE(Tier.Freemium),
	FLUTTER(Tier.Freemium),
	REACT_NATIVE(Tier.Freemium),
	IOS(Tier.Pro);

	private final @NotNull Tier level;

	BuildToolType(@NotNull Tier level) {
		this.level = level;
	}
}