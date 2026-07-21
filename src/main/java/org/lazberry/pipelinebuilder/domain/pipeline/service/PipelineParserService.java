package org.lazberry.pipelinebuilder.domain.pipeline.service;

import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.Contract;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.PipelineStep;
import org.lazberry.pipelinebuilder.domain.pipeline.ProcessStep;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.lazberry.pipelinebuilder.domain.user.repository.PipelineStepRepository;
import org.lazberry.pipelinebuilder.settings.Icon;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class PipelineParserService {
	private final PipelineStepRepository pipelineStepRepository;

	public BuildToolType detectBuildTool(List<String> fileNames) {
		if (fileNames.contains("build.gradle") || fileNames.contains("build.gradle.kts")) {
			return BuildToolType.GRADLE;
		} else if (fileNames.contains("pubspec.yaml")) {
			return BuildToolType.FLUTTER;
		} else if (fileNames.contains("package.json")) {
			return BuildToolType.REACT_NATIVE;
		} else if (fileNames.stream().anyMatch(file -> file.endsWith(".xcodeproj") || file.equals("Podfile"))) {
			return BuildToolType.IOS;
		}

		throw new IllegalArgumentException("Unsupported or unrecognized project structure.");
	}

	@Transactional
	public List<PipelineStep> generateDefaultSteps(Pipeline pipeline) {
		List<PipelineStep> steps = switch (pipeline.getBuildToolType()) {
			case GRADLE -> List.of(
					createStep(ProcessStep.FIND_BUILD, 1, Icon.FINDING_BUILD, pipeline),
					createStep(ProcessStep.FETCH_SOURCE, 2, Icon.GIT_BRANCH, pipeline),
					createStep(ProcessStep.PARSE_BUILD_SCRIPT, 3, Icon.CODE_BOX, pipeline),
					createStep(ProcessStep.COMPILE, 4, Icon.COMPILE, pipeline),
					createStep(ProcessStep.BUILD, 5, Icon.BUILD, pipeline),
					createStep(ProcessStep.TRANSFER_ARTIFACT, 6, Icon.TRANSFER, pipeline),
					createStep(ProcessStep.RELOAD, 7, Icon.RELOAD, pipeline)
			);
			case FLUTTER -> List.of(
					createStep(ProcessStep.FIND_BUILD, 1, Icon.FINDING_BUILD, pipeline),
					createStep(ProcessStep.FETCH_SOURCE, 2, Icon.GIT_BRANCH, pipeline),
					createStep(ProcessStep.FLUTTER_PUB, 3, Icon.FLUTTER, pipeline),
					createStep(ProcessStep.BUILD_MOBILE, 4, Icon.CODE_BOX, pipeline),
					createStep(ProcessStep.TRANSFER_ARTIFACT, 5, Icon.TRANSFER, pipeline)
			);
			default -> List.of(
					createStep(ProcessStep.FIND_BUILD, 1, Icon.FINDING_BUILD, pipeline),
					createStep(ProcessStep.FETCH_SOURCE, 2, Icon.GIT_BRANCH, pipeline),
					createStep(ProcessStep.COMPILE, 3, Icon.COMPILE, pipeline),
					createStep(ProcessStep.TRANSFER_ARTIFACT, 4, Icon.TRANSFER, pipeline)
			);
		};

		return pipelineStepRepository.saveAll(steps);
	}

	@Contract(pure = true)
	private @NotNull PipelineStep createStep(ProcessStep step, int order, Icon icon, Pipeline pipeline) {
		return PipelineStep.builder()
				.step(step)
				.stepOrder(order)
				.iconType(icon)
				.pipeline(pipeline)
				.build();
	}
}
