package org.lazberry.pipelinebuilder.domain.pipeline.controller;

import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.NotNull;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.PipelineCreateRequestDto;
import org.lazberry.pipelinebuilder.domain.pipeline.service.PipelineService;
import org.lazberry.pipelinebuilder.domain.user.domain.User;
import org.lazberry.pipelinebuilder.domain.user.repository.UserRepository;
import org.lazberry.pipelinebuilder.global.common.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;

import javax.swing.JFileChooser;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineController {

    private final PipelineService pipelineService;
    private final UserRepository userRepository;

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<@NotNull ApiResponse<Void>> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
    }

    @GetMapping
    public ApiResponse<java.util.List<java.util.Map<String, Object>>> getAllPipelines() {
        List<Map<String, Object>> pipelines = pipelineService.getAllPipelines();
        return ApiResponse.success("Pipelines retrieved successfully.", pipelines);
    }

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

    @GetMapping("/github/default-branch")
    public ApiResponse<String> getDefaultBranch(@RequestParam String repoUrl) {
        String defaultBranch = pipelineService.fetchGithubDefaultBranch(repoUrl);
        return ApiResponse.success("Branch resolved successfully.", defaultBranch);
    }

    @GetMapping("/local-destination/pick")
    public ApiResponse<String> pickLocalDestination() {
        if (GraphicsEnvironment.isHeadless()) {
            return ApiResponse.error("Folder picker is unavailable in headless mode.");
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select local artifact destination");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setAcceptAllFileFilterUsed(false);

        int result = chooser.showOpenDialog(null);
        if (result != JFileChooser.APPROVE_OPTION) {
            return ApiResponse.error("Folder selection cancelled.");
        }

        File selectedDirectory = chooser.getSelectedFile();
        return ApiResponse.success("Folder selected successfully.", selectedDirectory.getAbsolutePath());
    }

    @PostMapping("/{pipelineId}/run")
    public ApiResponse<String> runPipeline(@PathVariable Long pipelineId) {
        pipelineService.runPipeline(pipelineId);
        return ApiResponse.success("Pipeline execution started.", null);
    }

    @PostMapping("/{pipelineId}/stop")
    public ApiResponse<String> stopPipeline(@PathVariable Long pipelineId) {
        pipelineService.stopPipeline(pipelineId);
        return ApiResponse.success("Pipeline execution stopped.", null);
    }

    @PutMapping("/{pipelineId}")
    public ApiResponse<String> renamePipeline(@PathVariable Long pipelineId, @RequestParam String name) {
        pipelineService.renamePipeline(pipelineId, name);
        return ApiResponse.success("Pipeline renamed successfully.", name);
    }

    @DeleteMapping("/{pipelineId}")
    public ApiResponse<String> deletePipeline(@PathVariable Long pipelineId) {
        pipelineService.deletePipeline(pipelineId);
        return ApiResponse.success("Pipeline deleted successfully.", null);
    }
}
