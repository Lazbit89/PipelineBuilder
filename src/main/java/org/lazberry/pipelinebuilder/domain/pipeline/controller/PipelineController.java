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
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/pipelines")
@RequiredArgsConstructor
public class PipelineController {

    private final PipelineService pipelineService;
    private final UserRepository userRepository;
    private final org.lazberry.pipelinebuilder.domain.pipeline.service.LocalBuildExecutorService buildExecutorService;
    private final OAuth2AuthorizedClientService authorizedClientService;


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

    /**
     * Returns the authenticated GitHub user's own repository list (up to 100, sorted by updated).
     * Uses the stored OAuth2 access token to call GitHub REST API.
     */
    @GetMapping("/github/my-repos")
    public ApiResponse<String> getMyGithubRepos(Principal principal) {
        if (principal == null) {
            return ApiResponse.error("Not authenticated.");
        }
        try {
            OAuth2AuthenticationToken authToken = (OAuth2AuthenticationToken) principal;
            OAuth2AuthorizedClient client = authorizedClientService.loadAuthorizedClient(
                    authToken.getAuthorizedClientRegistrationId(), authToken.getName());
            if (client == null || client.getAccessToken() == null) {
                return ApiResponse.error("No OAuth2 access token found.");
            }
            String accessToken = client.getAccessToken().getTokenValue();

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.github.com/user/repos?sort=updated&per_page=100&affiliation=owner"))
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .GET().build();

            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                return ApiResponse.success("Repositories retrieved.", response.body());
            } else {
                return ApiResponse.error("GitHub API error: " + response.statusCode());
            }
        } catch (Exception e) {
            return ApiResponse.error("Failed to fetch repositories: " + e.getMessage());
        }
    }

    @GetMapping("/local-destination/pick")
    public ApiResponse<String> pickLocalDestination() {
        try {
            String os = System.getProperty("os.name").toLowerCase();
            String selected;

            if (os.contains("win")) {
                // Windows: Clean C# FolderBrowserDialog call via PowerShell with STA thread and UTF-8 encoding
                String ps = "[void][System.Reflection.Assembly]::LoadWithPartialName('System.Windows.Forms'); " +
                        "$dialog = New-Object System.Windows.Forms.FolderBrowserDialog; " +
                        "$dialog.Description = 'Select artifact destination folder'; " +
                        "$result = $dialog.ShowDialog(); " +
                        "if ($result -eq [System.Windows.Forms.DialogResult]::OK) { Write-Output $dialog.SelectedPath } else { Write-Output '' }";
                Process proc = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", ps)
                        .redirectErrorStream(true).start();
                selected = new String(proc.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
                proc.waitFor();
            } else if (os.contains("mac")) {
                // macOS: osascript AppleScript
                Process proc = new ProcessBuilder("osascript", "-e",
                        "POSIX path of (choose folder with prompt \"Select artifact destination folder\")")
                        .redirectErrorStream(true).start();
                selected = new String(proc.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
                proc.waitFor();
            } else {
                // Linux: zenity GTK dialog
                Process proc = new ProcessBuilder("zenity", "--file-selection",
                        "--directory", "--title=Select artifact destination folder")
                        .redirectErrorStream(true).start();
                selected = new String(proc.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
                proc.waitFor();
            }

            if (selected == null || selected.isBlank()) {
                return ApiResponse.error("Folder selection cancelled.");
            }
            return ApiResponse.success("Folder selected successfully.", selected);
        } catch (Exception e) {
            return ApiResponse.error("Folder picker failed: " + e.getMessage());
        }
    }

    /**
     * Called by the frontend when the user selects which artifact to use.
     * Unblocks the pipeline thread waiting on CountDownLatch.
     */
    @PostMapping("/{pipelineId}/select-artifact")
    public ApiResponse<String> selectArtifact(@PathVariable Long pipelineId, @RequestParam String artifactName) {
        buildExecutorService.submitArtifactSelection(pipelineId, artifactName);
        return ApiResponse.success("Artifact selection accepted.", artifactName);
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

    @GetMapping("/{pipelineId}/readme")
    public ApiResponse<String> getReadme(@PathVariable Long pipelineId) {
        String readme = pipelineService.getReadme(pipelineId);
        if (readme == null) {
            return ApiResponse.error("README.md not found.");
        }
        return ApiResponse.success("README.md retrieved successfully.", readme);
    }
}
