package org.lazberry.pipelinebuilder.domain.pipeline.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.CacheClearResponseDto;
import org.lazberry.pipelinebuilder.domain.pipeline.strategy.BuildStrategy;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.lazberry.pipelinebuilder.domain.user.repository.PipelineStepRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PipelineCacheService {
	private final PipelineStepRepository pipelineRepository;
	private final ProcessRunner processRunner;
	private final List<BuildStrategy> buildStrategies;
	private final LocalBuildExecutorService buildExecutorService;

	@Transactional
	public CacheClearResponseDto clearCacheAndRebuild(Long pipelineId, boolean triggerRebuild) {
		Pipeline pipeline = pipelineRepository.findById(pipelineId)
				.orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId)).getPipeline();

		File workingDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);

		if (!workingDir.exists()) {
			return CacheClearResponseDto.builder()
					.pipelineId(pipelineId)
					.isSuccess(true)
					.message("Workspace directory was already clean.")
					.isRebuildTriggered(false)
					.build();
		}

		BuildStrategy strategy = findStrategy(pipeline.getBuildToolType());

		boolean cleanSuccess = processRunner.executeCommand(
				workingDir,
				strategy.getCleanCommand(),
				5,
				line -> System.out.println("[CleanLog] " + line)
		);

		if (!cleanSuccess) {
			return CacheClearResponseDto.builder()
					.pipelineId(pipelineId)
					.isSuccess(false)
					.message("Failed to execute clean command: " + strategy.getCleanCommand())
					.isRebuildTriggered(false)
					.build();
		}

		if (triggerRebuild) new Thread(() -> buildExecutorService.executePipeline(pipeline)).start();

		return CacheClearResponseDto.builder()
				.pipelineId(pipelineId)
				.isSuccess(true)
				.message("Build cache cleared successfully using " + strategy.getSupportedType() + " strategy!")
				.isRebuildTriggered(triggerRebuild)
				.build();
	}

	private BuildStrategy findStrategy(BuildToolType type) {
		return buildStrategies.stream()
				.filter(s -> s.getSupportedType() == type)
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unsupported build tool type: " + type));
	}
}
