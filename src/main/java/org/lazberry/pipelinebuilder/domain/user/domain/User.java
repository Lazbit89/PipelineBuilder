package org.lazberry.pipelinebuilder.domain.user.domain;

import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import org.lazberry.pipelinebuilder.domain.user.access.Tier;

import java.time.LocalDateTime;

@Entity
@Getter
@Table(name = "users")
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {
	@EqualsAndHashCode.Include
	private @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
	private @Column(nullable = false, unique = true) Long githubId;
	@EqualsAndHashCode.Exclude
	private @Column(nullable = false) String username = "user";
	private @Nullable String email;
	private @Nullable String avatarUrl;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Role role = Role.USER;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Tier tier = Tier.Freemium;

	private LocalDateTime proExpiredAt;
	private Long buildCredits;

	@Builder
	public User(Long githubId,
	            @NotNull String username,
	            @Nullable String email,
	            @Nullable String avatarUrl,
	            @NotNull Role role,
	            @NotNull Tier tier,
	            @Nullable Long buildCredits) {
		this.githubId = githubId;
		this.username = username;
		this.email = email;
		this.avatarUrl = avatarUrl;
		this.role = role == null ? Role.USER : role;
		this.tier = tier == null ? Tier.Freemium : tier;
		this.buildCredits = buildCredits == null ? 300L : buildCredits;
	}

	public void updateUserProfile(@NotNull String name, @NotNull String email, @NotNull String avatarUrl) {
		this.username = name;
		this.email = email;
		this.avatarUrl = avatarUrl;
	}

	public void upgradeToPro(@NotNull LocalDateTime expiration) {
		this.tier = Tier.Pro;
		this.proExpiredAt = expiration;
	}
}
