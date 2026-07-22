package org.lazberry.pipelinebuilder.domain.user.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.user.domain.Role;
import org.lazberry.pipelinebuilder.domain.user.domain.User;
import org.lazberry.pipelinebuilder.domain.user.repository.UserRepository;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class GithubOAuth2UserService extends DefaultOAuth2UserService {
	private final UserRepository userRepository;

	@Override
	@Transactional
	public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {
		OAuth2User oAuth2User = super.loadUser(userRequest);
		Map<String, Object> attributes = oAuth2User.getAttributes();

		Long githubId = ((Number) attributes.get("id")).longValue();
		String username = (String) attributes.get("login");
		String email = (String) attributes.get("email");
		String avatarUrl = (String) attributes.get("avatar_url");

		User ignored = userRepository.findByGithubId(githubId)
				.map(entity -> {
					entity.updateUserProfile(username, email, avatarUrl);
					return entity;
				})
				.orElseGet(() -> userRepository.save(
						User.builder()
								.githubId(githubId)
								.username(username)
								.email(email)
								.avatarUrl(avatarUrl)
								.role(Role.USER)
								.tier(org.lazberry.pipelinebuilder.domain.user.access.Tier.Freemium)
								.build()
				));

		return oAuth2User;
	}
}
