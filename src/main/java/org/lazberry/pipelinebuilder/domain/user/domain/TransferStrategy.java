package org.lazberry.pipelinebuilder.domain.user.domain;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.lazberry.pipelinebuilder.domain.user.access.Tier;

@Getter
public enum TransferStrategy {
	LOCAL(Tier.Freemium),
	NETWORK(Tier.Pro),
	BLUETOOTH_P2P(Tier.Pro);

	private final @NotNull Tier level;

	TransferStrategy(@NotNull Tier level) {
		this.level = level;
	}
}