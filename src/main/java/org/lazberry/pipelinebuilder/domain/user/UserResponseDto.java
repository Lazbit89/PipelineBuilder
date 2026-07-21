package org.lazberry.pipelinebuilder.domain.user;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Getter;
import org.lazberry.pipelinebuilder.domain.user.access.Tier;
import org.lazberry.pipelinebuilder.domain.user.domain.Role;
import org.lazberry.pipelinebuilder.domain.user.domain.User;

import java.time.LocalDateTime;

@Getter
@Builder
public class UserResponseDto {
	private final @NotNull Long id;
	private final @NotNull Long githubId;
	private final @NotNull String username;
	private final @Nullable String email;
	private final @Nullable String avatarUrl;
	private final @NotNull Role role;
	private final @NotNull Tier tier;
	private final @Nullable LocalDateTime proExpiredAt;
	private final @NotNull Long buildCredits;

	public static @NotNull UserResponseDto from(@NotNull User user) {
		return UserResponseDto.builder()
				.id(user.getId())
				.githubId(user.getGithubId())
				.username(user.getUsername())
				.email(user.getEmail())
				.avatarUrl(user.getAvatarUrl())
				.role(user.getRole())
				.tier(user.getTier())
				.proExpiredAt(user.getProExpiredAt())
				.buildCredits(user.getBuildCredits())
				.build();
	}
}
