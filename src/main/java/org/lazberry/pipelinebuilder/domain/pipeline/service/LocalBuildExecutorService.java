package org.lazberry.pipelinebuilder.domain.pipeline.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.ProcessStep;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.BuildLogMessage;
import org.lazberry.pipelinebuilder.domain.pipeline.strategy.BuildStrategy;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LocalBuildExecutorService {

	private final ProcessRunner processRunner;
	private final LogParser logParser;
	private final BuildProgressPublisher progressPublisher;
	private final PipelineExecutionService executionService;
	private final List<BuildStrategy> buildStrategies;

	public void executePipeline(Pipeline pipeline) {
		Long pipelineId = pipeline.getId();
		File workingDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);

		if (!workingDir.exists())
			if (!workingDir.mkdirs()) return;

		try {
			String gitCmd = "git clone -b " + pipeline.getBranch() + " " + pipeline.getRepositoryUrl() + " .";
			boolean gitSuccess = processRunner.executeCommand(workingDir, gitCmd, 5, line -> publishLog(pipelineId, "Git", line, false));

			if (!gitSuccess) {
				executionService.handleBuildError(pipeline, ProcessStep.FETCH_SOURCE, "GitRepo", 0, List.of("Failed to clone repository"), "Git Clone Failed");
				return;
			}

			BuildStrategy strategy = findStrategy(pipeline.getBuildToolType());

			List<String> rawLogs = new ArrayList<>();
			final LogParser.ParsedError[] detectedError = {null};

			boolean buildSuccess = processRunner.executeCommand(workingDir, strategy.getBuildCommand(), 15, line -> {
				rawLogs.add(line);
				LogParser.ParsedError parsed = logParser.parseErrorLine(line);
				if (parsed != null) detectedError[0] = parsed;
				publishLog(pipelineId, strategy.getSupportedType().name(), line, parsed != null);
			});

			if (!buildSuccess) {
				LogParser.ParsedError err = detectedError[0];
				String errClass = (err != null) ? err.getFileName() : "UnknownFile.kt";
				int errLine = (err != null) ? err.getLineNumber() : 1;

				executionService.handleBuildError(
						pipeline,
						ProcessStep.COMPILE,
						errClass,
						errLine,
						rawLogs.subList(Math.max(0, rawLogs.size() - 10), rawLogs.size()),
						String.join("\n", rawLogs)
				);
				return;
			}

			File artifact = strategy.findArtifact(workingDir);
			if (artifact != null) {
				publishLog(pipelineId, "ArtifactEngine", "Artifact successfully created: " + artifact.getName(), false);
			}

		} finally {

		}
	}

	private BuildStrategy findStrategy(BuildToolType type) {
		return buildStrategies.stream()
				.filter(s -> s.getSupportedType() == type)
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unsupported build tool type: " + type));
	}

	private void publishLog(Long pipelineId, String className, String line, boolean isError) {
		progressPublisher.publishLiveLog(pipelineId, BuildLogMessage.builder()
				.pipelineId(pipelineId)
				.className(className)
				.currentLineContent(line)
				.lineNumber(1)
				.isError(isError)
				.build());
	}
}