package org.lazberry.pipelinebuilder.domain.user.controller;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.user.UserResponseDto;
import org.lazberry.pipelinebuilder.domain.user.repository.UserRepository;
import org.lazberry.pipelinebuilder.global.common.ApiResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {
	private final UserRepository userRepository;

	@GetMapping("/me")
	public ApiResponse<UserResponseDto> getMyInfo(@AuthenticationPrincipal OAuth2User oAuth2User) {
		if (oAuth2User == null) return ApiResponse.error("Unverified User.");

		Long githubId = ((Number) oAuth2User.getAttributes().get("id")).longValue();

		var user = userRepository.findByGithubId(githubId)
				.orElseThrow(() -> new IllegalArgumentException("Target user is not found!"));

		return ApiResponse.success("User Info successfully found.", UserResponseDto.from(user));
	}

	@org.springframework.web.bind.annotation.PatchMapping("/tier")
	@org.springframework.transaction.annotation.Transactional
	public ApiResponse<UserResponseDto> updateTier(@AuthenticationPrincipal OAuth2User oAuth2User,
	                                               @org.springframework.web.bind.annotation.RequestParam org.lazberry.pipelinebuilder.domain.user.access.Tier tier) {
		if (oAuth2User == null) return ApiResponse.error("Unverified User.");

		Long githubId = ((Number) oAuth2User.getAttributes().get("id")).longValue();

		var user = userRepository.findByGithubId(githubId)
				.orElseThrow(() -> new IllegalArgumentException("Target user is not found!"));

		user.updateTier(tier);
		userRepository.save(user);

		return ApiResponse.success("Tier updated to " + tier.name() + " successfully.", UserResponseDto.from(user));
	}
}
