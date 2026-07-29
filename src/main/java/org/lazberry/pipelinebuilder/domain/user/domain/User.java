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
		this.buildCredits = buildCredits == null ? getDefaultCreditsForTier(this.tier) : buildCredits;
	}

	public static long getDefaultCreditsForTier(Tier tier) {
		if (tier == Tier.Pro) return 100L;
		if (tier == Tier.UltimatePro) return 300L;
		return 25L;
	}

	public void updateUserProfile(@NotNull String name, @NotNull String email, @NotNull String avatarUrl) {
		this.username = name;
		this.email = email;
		this.avatarUrl = avatarUrl;
	}

	public void upgradeToPro(@NotNull LocalDateTime expiration) {
		this.tier = Tier.Pro;
		this.proExpiredAt = expiration;
		this.buildCredits = 100L;
	}

	public void updateTier(@NotNull Tier tier) {
		this.tier = tier;
		this.buildCredits = getDefaultCreditsForTier(tier);
		if (tier != Tier.Freemium) {
			this.proExpiredAt = LocalDateTime.now().plusDays(30);
		} else {
			this.proExpiredAt = null;
		}
	}

	public boolean canUseTransferStrategy(@NotNull TransferStrategy strategy) {
		if (strategy == TransferStrategy.LOCAL) return true;
		return this.tier == Tier.Pro || this.tier == Tier.UltimatePro;
	}

	public void consumeBuildCredit() {
		if (this.buildCredits != null && this.buildCredits > 0) {
			this.buildCredits--;
		}
	}
}
