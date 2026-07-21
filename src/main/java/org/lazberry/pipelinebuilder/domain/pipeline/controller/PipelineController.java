package org.lazberry.pipelinebuilder.domain.pipeline.controller;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.PipelineCreateRequestDto;
import org.lazberry.pipelinebuilder.domain.pipeline.service.PipelineService;
import org.lazberry.pipelinebuilder.domain.user.domain.User;
import org.lazberry.pipelinebuilder.domain.user.repository.UserRepository;
import org.lazberry.pipelinebuilder.global.common.ApiResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineController {

    private final PipelineService pipelineService;
    private final UserRepository userRepository;

    @PostMapping
    public ApiResponse<Long> createPipeline(
            @RequestBody PipelineCreateRequestDto requestDto,
            @AuthenticationPrincipal OAuth2User oAuth2User) {
        
        if (oAuth2User == null) {
            return ApiResponse.error("Unverified User.");
        }

        Long githubId = ((Number) oAuth2User.getAttributes().get("id")).longValue();
        User user = userRepository.findByGithubId(githubId)
                .orElseThrow(() -> new IllegalArgumentException("Target user is not found!"));

        Pipeline pipeline = pipelineService.createPipeline(requestDto, user);
        return ApiResponse.success("Pipeline created successfully.", pipeline.getId());
    }
}
