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

    @Transactional
    public Pipeline createPipeline(PipelineCreateRequestDto dto, User user) {
        Pipeline pipeline = Pipeline.builder()
                .name(dto.getName())
                .repositoryUrl(dto.getRepositoryUrl())
                .branch(dto.getBranch())
                .buildToolType(dto.getBuildToolType())
                .transferStrategy(dto.getTransferStrategy())
                .user(user)
                .build();

        Pipeline savedPipeline = pipelineRepository.save(pipeline);
        
        // Generate default steps for the pipeline
        pipelineParserService.generateDefaultSteps(savedPipeline);

        return savedPipeline;
    }
}
