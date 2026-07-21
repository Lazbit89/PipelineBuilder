package org.lazberry.pipelinebuilder.domain.pipeline.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.AiErrorFixResponseDto;
import org.lazberry.pipelinebuilder.domain.user.access.Tier;
import org.lazberry.pipelinebuilder.domain.user.domain.User;
import org.lazberry.pipelinebuilder.domain.user.repository.PipelineStepRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AiErrorAnalysisService {
	private final PipelineStepRepository pipelineRepository;

	@Transactional(readOnly = true)
	public AiErrorFixResponseDto analyzeAndGenerateFix(Long pipelineId, String className, int lineNumber, String rawLog, List<String> codeSnippet) {
		Pipeline pipeline = pipelineRepository.findById(pipelineId)
				.orElseThrow(() -> new IllegalArgumentException("Pipeline not found with ID: " + pipelineId)).getPipeline();

		User user = pipeline.getUser();

		if (user.getTier() != Tier.UltimatePro) {
			return AiErrorFixResponseDto.builder()
					.pipelineId(pipelineId)
					.failedClassName(className)
					.errorLineNumber(lineNumber)
					.rootCauseAnalysis("🔒 AI Error Fix is exclusive to Ultra Pro tier users.")
					.suggestedFixCode("// Upgrade to Ultra Pro to unlock automatic code fix suggestions.")
					.isUltraProAuthorized(false)
					.build();
		}

		String prompt = buildAiPrompt(className, lineNumber, rawLog, codeSnippet);

		// TODO: Spring AI ChatClient / OpenAI API 호출 로직 연결 위치
		String aiAnalysisResult = "Detected unresolved reference or type mismatch on line " + lineNumber + ".";
		String aiSuggestedFix = "// Suggested Fix for " + className + "\n// Replace line " + lineNumber + " with proper type casting or null check.";

		return AiErrorFixResponseDto.builder()
				.pipelineId(pipelineId)
				.failedClassName(className)
				.errorLineNumber(lineNumber)
				.rootCauseAnalysis(aiAnalysisResult)
				.suggestedFixCode(aiSuggestedFix)
				.isUltraProAuthorized(true)
				.build();
	}

	private String buildAiPrompt(String className, int lineNumber, String rawLog, List<String> codeSnippet) {
		StringBuilder sb = new StringBuilder();
		sb.append("You are an expert CI/CD and Compiler Diagnostic Assistant.\n");
		sb.append("Analyze the following compilation error and provide a concise root cause analysis and fixed code snippet.\n\n");
		sb.append("File: ").append(className).append(" (Line: ").append(lineNumber).append(")\n");
		sb.append("--- Code Context ---\n");
		codeSnippet.forEach(line -> sb.append(line).append("\n"));
		sb.append("--- Terminal Raw Error Log ---\n");
		sb.append(rawLog);
		return sb.toString();
	}
}
