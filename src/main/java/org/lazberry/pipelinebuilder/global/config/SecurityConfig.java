package org.lazberry.pipelinebuilder.global.config;

import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.user.service.GithubOAuth2UserService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {
	private final GithubOAuth2UserService customOAuth2UserService;

	@Bean
	public @NotNull SecurityFilterChain filterChain(
			@NotNull HttpSecurity http,
			ClientRegistrationRepository clientRegistrationRepository) throws Exception {
		http
				.csrf(AbstractHttpConfigurer::disable)
				.headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::disable)) // H2 Console 허용
				.authorizeHttpRequests(auth -> auth
						.anyRequest().permitAll()
				)
				.oauth2Login(oauth ->
						oauth
								.loginPage("/")
								.defaultSuccessUrl("/", true)
								.failureUrl("/?error=oauth")
								.authorizationEndpoint(authorization -> authorization
										.authorizationRequestResolver(
												customAuthorizationRequestResolver(clientRegistrationRepository)
										)
								)
								.userInfoEndpoint(userInfo ->
										userInfo.userService(customOAuth2UserService)));

		return http.build();
	}

	private OAuth2AuthorizationRequestResolver customAuthorizationRequestResolver(
			ClientRegistrationRepository clientRegistrationRepository) {
		DefaultOAuth2AuthorizationRequestResolver resolver =
				new DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository, "/oauth2/authorization");

		resolver.setAuthorizationRequestCustomizer(customizer -> customizer.additionalParameters(params -> {
			RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
			if (attributes instanceof ServletRequestAttributes) {
				jakarta.servlet.http.HttpServletRequest request = ((ServletRequestAttributes) attributes).getRequest();
				String prompt = request.getParameter("prompt");
				if (prompt != null && !prompt.isBlank()) {
					params.put("prompt", prompt);
				}
			}
		}));

		return resolver;
	}
}
