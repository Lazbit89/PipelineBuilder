package org.lazberry.pipelinebuilder.domain.user.domain;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.user.access.AccessLevel;

@RequiredArgsConstructor
public enum Role {
	ADMIN(AccessLevel.ADMIN),
	USER(AccessLevel.LOW);

	private final @Getter @NotNull AccessLevel accessLevel;
}
