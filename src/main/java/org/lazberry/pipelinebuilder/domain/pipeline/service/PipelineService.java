package org.lazberry.pipelinebuilder.domain.pipeline.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.PipelineCreateRequestDto;
import org.lazberry.pipelinebuilder.domain.pipeline.repository.PipelineRepository;
import org.lazberry.pipelinebuilder.domain.user.domain.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PipelineService {

    private final PipelineRepository pipelineRepository;
    private final PipelineParserService pipelineParserService;
    private final LocalBuildExecutorService buildExecutorService;
    private final org.lazberry.pipelinebuilder.domain.user.repository.PipelineStepRepository pipelineStepRepository;

    @Transactional
    public Pipeline createPipeline(PipelineCreateRequestDto dto, User user) {
        if (pipelineRepository.existsByName(dto.getName())) {
            throw new IllegalArgumentException("Pipeline with the name '" + dto.getName() + "' already exists!");
        }

        Pipeline pipeline = Pipeline.builder()
                .name(dto.getName())
                .repositoryUrl(dto.getRepositoryUrl())
                .branch(dto.getBranch())
                .buildToolType(dto.getBuildToolType())
                .transferStrategy(dto.getTransferStrategy())
                .localMovePath(dto.getLocalMovePath())
                .user(user)
                .build();

        Pipeline savedPipeline = pipelineRepository.save(pipeline);
        
        // Generate default steps for the pipeline
        pipelineParserService.generateDefaultSteps(savedPipeline);

        // Auto trigger execution in a background thread
        new Thread(() -> buildExecutorService.executePipeline(savedPipeline)).start();

        return savedPipeline;
    }

    public void runPipeline(Long pipelineId) {
        Pipeline pipeline = pipelineRepository.findById(pipelineId)
                .orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId));
        new Thread(() -> buildExecutorService.executePipeline(pipeline)).start();
    }

    public void stopPipeline(Long pipelineId) {
        buildExecutorService.stopPipeline(pipelineId);
    }

    @Transactional
    public Pipeline renamePipeline(Long pipelineId, String newName) {
        if (pipelineRepository.existsByName(newName)) {
            throw new IllegalArgumentException("Pipeline with the name '" + newName + "' already exists!");
        }
        Pipeline pipeline = pipelineRepository.findById(pipelineId)
                .orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId));
        pipeline.updateName(newName);
        return pipelineRepository.save(pipeline);
    }

    @Transactional
    public void deletePipeline(Long pipelineId) {
        Pipeline pipeline = pipelineRepository.findById(pipelineId)
                .orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId));
        pipelineStepRepository.deleteByPipeline(pipeline);
        pipelineRepository.delete(pipeline);
    }

    public java.util.List<java.util.Map<String, Object>> getAllPipelines() {
        return pipelineRepository.findAll().stream()
                .map(p -> {
                    java.util.Map<String, Object> map = new java.util.HashMap<>();
                    map.put("id", p.getId());
                    map.put("name", p.getName());
                    map.put("repositoryUrl", p.getRepositoryUrl());
                    map.put("branch", p.getBranch());
                    map.put("buildToolType", p.getBuildToolType().name());
                    map.put("transferStrategy", p.getTransferStrategy().name());
                    map.put("localMovePath", p.getLocalMovePath());
                    return map;
                })
                .collect(java.util.stream.Collectors.toList());
    }

    public String fetchGithubDefaultBranch(String repoUrl) {
        if (repoUrl == null || repoUrl.isBlank()) {
            return "main";
        }
        try {
            String clean = repoUrl.trim();
            if (clean.endsWith(".git")) {
                clean = clean.substring(0, clean.length() - 4);
            }
            String[] parts = clean.split("github.com/");
            if (parts.length < 2) {
                return "main";
            }
            String path = parts[1];
            String apiUrl = "https://api.github.com/repos/" + path;

            org.springframework.web.client.RestTemplate restTemplate = new org.springframework.web.client.RestTemplate();
            java.util.Map response = restTemplate.getForObject(apiUrl, java.util.Map.class);
            if (response != null && response.containsKey("default_branch")) {
                return (String) response.get("default_branch");
            }
        } catch (Exception e) {
            // Fallback default
        }
        return "main";
    }
}
