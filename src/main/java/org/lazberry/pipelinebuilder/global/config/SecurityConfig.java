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
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {
	private final GithubOAuth2UserService customOAuth2UserService;

	@Bean
	public @NotNull SecurityFilterChain filterChain(@NotNull HttpSecurity http) throws Exception {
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
								.userInfoEndpoint(userInfo ->
										userInfo.userService(customOAuth2UserService)));

		return http.build();
	}
}
