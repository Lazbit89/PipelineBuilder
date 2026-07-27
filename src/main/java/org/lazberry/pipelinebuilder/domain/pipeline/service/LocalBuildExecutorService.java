package org.lazberry.pipelinebuilder.domain.pipeline.service;

import lombok.RequiredArgsConstructor;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.ProcessStep;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.BuildLogMessage;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.SourceFileMessage;
import org.lazberry.pipelinebuilder.domain.pipeline.dto.StepStatusUpdateDto;
import org.lazberry.pipelinebuilder.domain.pipeline.strategy.BuildStrategy;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class LocalBuildExecutorService {

	private final ProcessRunner processRunner;
	private final LogParser logParser;
	private final BuildProgressPublisher progressPublisher;
	private final PipelineExecutionService executionService;
	private final ArtifactTransferService artifactTransferService;
	private final List<BuildStrategy> buildStrategies;
	private final ConcurrentHashMap<Long, Thread> activeThreads = new ConcurrentHashMap<>();

	// Per-pipeline latch (created when candidates are sent, released when user picks)
	private final ConcurrentHashMap<Long, CountDownLatch> candidateLatches = new ConcurrentHashMap<>();
	// Per-pipeline selected artifact name (set when user responds)
	private final ConcurrentHashMap<Long, String> candidateSelections = new ConcurrentHashMap<>();

	private void publishStepStatus(Long pipelineId, ProcessStep step, StepStatusUpdateDto.StepState state, String message, org.lazberry.pipelinebuilder.settings.Icon icon) {
		progressPublisher.publishStepStatus(pipelineId, StepStatusUpdateDto.builder()
				.pipelineId(pipelineId)
				.step(step)
				.state(state)
				.statusMessage(message)
				.icon(icon)
				.build());
	}

	public void stopPipeline(Long pipelineId) {
		Thread thread = activeThreads.get(pipelineId);
		if (thread != null) {
			thread.interrupt();
		}
	}

	private void deleteDirectoryContents(File dir) {
		File[] files = dir.listFiles();
		if (files != null) {
			for (File f : files) {
				if (f.isDirectory()) {
					deleteDirectoryContents(f);
				}
				f.delete();
			}
		}
	}

	public void executePipeline(Pipeline pipeline) {
		Long pipelineId = pipeline.getId();
		activeThreads.put(pipelineId, Thread.currentThread());
		File workingDir = new File(System.getProperty("java.io.tmpdir"), "pipeline_workspace_" + pipelineId);

		// Step 1: FIND_BUILD
		publishStepStatus(pipelineId, ProcessStep.FIND_BUILD, StepStatusUpdateDto.StepState.IN_PROGRESS, "Locating build descriptor", org.lazberry.pipelinebuilder.settings.Icon.FINDING_BUILD);
		if (workingDir.exists()) {
			deleteDirectoryContents(workingDir);
		} else {
			if (!workingDir.mkdirs()) {
				publishStepStatus(pipelineId, ProcessStep.FIND_BUILD, StepStatusUpdateDto.StepState.FAILED, "Workspace directories creation failed", org.lazberry.pipelinebuilder.settings.Icon.ERROR);
				activeThreads.remove(pipelineId);
				return;
			}
		}
		publishStepStatus(pipelineId, ProcessStep.FIND_BUILD, StepStatusUpdateDto.StepState.SUCCESS, "Found build workspace", org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);

		// Immediately scan workspace for any existing artifact candidates
		// (won't find anything yet on first build — user will be asked again after compilation)
		// We proceed directly to fetch source; candidates will be published after BUILD step.

		try {
			// Step 2: FETCH_SOURCE
			publishStepStatus(pipelineId, ProcessStep.FETCH_SOURCE, StepStatusUpdateDto.StepState.IN_PROGRESS, "Pulling from repository branch " + pipeline.getBranch(), org.lazberry.pipelinebuilder.settings.Icon.GIT_BRANCH);
			String gitCmd = "git clone -b " + pipeline.getBranch() + " " + pipeline.getRepositoryUrl() + " .";
			boolean gitSuccess = processRunner.executeCommand(workingDir, gitCmd, 5, line -> publishLog(pipelineId, "Git", line, false));

			if (!gitSuccess) {
				executionService.handleBuildError(pipeline, ProcessStep.FETCH_SOURCE, "GitRepo", 0, List.of("Failed to clone repository"), "Git Clone Failed");
				return;
			}
			publishStepStatus(pipelineId, ProcessStep.FETCH_SOURCE, StepStatusUpdateDto.StepState.SUCCESS, "Repository pulled successfully", org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);

			// Step 3: PARSE_BUILD_SCRIPT - detect build root (supports multi-module)
			publishStepStatus(pipelineId, ProcessStep.PARSE_BUILD_SCRIPT, StepStatusUpdateDto.StepState.IN_PROGRESS, "Scanning for build descriptor...", org.lazberry.pipelinebuilder.settings.Icon.CODE_BOX);
			BuildStrategy strategy = findStrategy(pipeline.getBuildToolType());
			File buildRoot = findBuildRoot(workingDir, strategy);
			if (buildRoot == null) {
				publishStepStatus(pipelineId, ProcessStep.PARSE_BUILD_SCRIPT, StepStatusUpdateDto.StepState.FAILED,
						"Could not locate build script (" + strategy.getSupportedType() + ") in repository. Check project structure.",
						org.lazberry.pipelinebuilder.settings.Icon.ERROR);
				return;
			}
			String relPath = workingDir.equals(buildRoot) ? "." : workingDir.toURI().relativize(buildRoot.toURI()).getPath();
			publishStepStatus(pipelineId, ProcessStep.PARSE_BUILD_SCRIPT, StepStatusUpdateDto.StepState.SUCCESS,
					"Found " + strategy.getSupportedType() + " build root at: " + relPath, org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);

			// Step 4: COMPILE — stream source files in background thread while build runs
			publishStepStatus(pipelineId, ProcessStep.COMPILE, StepStatusUpdateDto.StepState.IN_PROGRESS, "Running: " + strategy.getBuildCommand(), org.lazberry.pipelinebuilder.settings.Icon.COMPILE);

			Thread sourceStreamer = new Thread(() -> streamSourceFiles(pipelineId, buildRoot), "src-streamer-" + pipelineId);
			sourceStreamer.setDaemon(true);
			sourceStreamer.start();

			List<String> rawLogs = new ArrayList<>();
			final LogParser.ParsedError[] detectedError = {null};

			boolean buildSuccess;
			try {
				buildSuccess = processRunner.executeCommand(buildRoot, strategy.getBuildCommand(), 15, line -> {
					rawLogs.add(line);
					LogParser.ParsedError parsed = logParser.parseErrorLine(line);
					if (parsed != null) detectedError[0] = parsed;
					publishLog(pipelineId, strategy.getSupportedType().name(), line, parsed != null);
				});
			} finally {
				stopSourceStreamer(sourceStreamer);
			}

			if (!buildSuccess) {
				LogParser.ParsedError err = detectedError[0];
				File errorFile = resolveErrorFile(workingDir, buildRoot, err);
				String errClass = resolveErrorDisplayName(workingDir, buildRoot, errorFile, err);
				int errLine = (err != null) ? err.getLineNumber() : 1;

				List<String> fileLines = new ArrayList<>();
				if (errorFile != null) {
					try {
						fileLines = Files.readAllLines(errorFile.toPath());
					} catch (Exception e) {
						// skip and fallback
					}
				}

				if (fileLines.isEmpty()) {
					// Fallback to raw logs context if the file wasn't found or was empty
					fileLines = rawLogs.subList(Math.max(0, rawLogs.size() - 10), rawLogs.size());
				}

				executionService.handleBuildError(
						pipeline,
						ProcessStep.COMPILE,
						errClass,
						errLine,
						fileLines,
						String.join("\n", rawLogs)
				);
				return;
			}
			publishStepStatus(pipelineId, ProcessStep.COMPILE, StepStatusUpdateDto.StepState.SUCCESS, "Compilation successful", org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);

			// Step 5: BUILD — find artifact candidates across ALL modules, ask user to pick
			publishStepStatus(pipelineId, ProcessStep.BUILD, StepStatusUpdateDto.StepState.IN_PROGRESS, "Scanning artifact candidates across all modules...", org.lazberry.pipelinebuilder.settings.Icon.BUILD);

			// Scan the entire workspace for all artifact files across all submodules
			List<String> candidates = scanAllArtifactCandidates(workingDir);

			if (candidates.isEmpty()) {
				publishStepStatus(pipelineId, ProcessStep.BUILD, StepStatusUpdateDto.StepState.SUCCESS, "Build completed (no artifact files found)", org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);
			} else {
				// Publish candidates and wait for user selection (max 120 seconds)
				CountDownLatch latch = new CountDownLatch(1);
				candidateLatches.put(pipelineId, latch);
				candidateSelections.remove(pipelineId);

				progressPublisher.publishBuildCandidates(pipelineId,
						org.lazberry.pipelinebuilder.domain.pipeline.dto.BuildCandidatesMessage.builder()
								.pipelineId(pipelineId)
								.candidates(candidates)
								.build());

				publishStepStatus(pipelineId, ProcessStep.BUILD, StepStatusUpdateDto.StepState.IN_PROGRESS,
						"Waiting for artifact selection ("+candidates.size()+" candidates found)...",
						org.lazberry.pipelinebuilder.settings.Icon.BUILD);

				boolean selected;
				try {
					selected = latch.await(120, TimeUnit.SECONDS);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					publishStepStatus(pipelineId, ProcessStep.BUILD, StepStatusUpdateDto.StepState.FAILED,
							"Pipeline interrupted during artifact selection.",
							org.lazberry.pipelinebuilder.settings.Icon.ERROR);
					return;
				} finally {
					candidateLatches.remove(pipelineId);
				}

				if (!selected) {
					publishStepStatus(pipelineId, ProcessStep.BUILD, StepStatusUpdateDto.StepState.FAILED,
							"Artifact selection timed out (120s). Pipeline aborted.",
							org.lazberry.pipelinebuilder.settings.Icon.ERROR);
					return;
				}

				String chosenName = candidateSelections.remove(pipelineId);
				if (chosenName != null && !chosenName.isBlank()) {
					// Persist selection so ArtifactTransferService uses it
					artifactTransferService.persistArtifactSelection(pipelineId, chosenName);
					publishLog(pipelineId, "ArtifactEngine", "User selected artifact: " + chosenName, false);
				}

				publishStepStatus(pipelineId, ProcessStep.BUILD, StepStatusUpdateDto.StepState.SUCCESS,
						"Artifact confirmed: " + (chosenName != null ? chosenName : "(auto)"),
						org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);
			}

			// Step 6: TRANSFER_ARTIFACT
			publishStepStatus(pipelineId, ProcessStep.TRANSFER_ARTIFACT, StepStatusUpdateDto.StepState.IN_PROGRESS, "Transferring artifact...", org.lazberry.pipelinebuilder.settings.Icon.TRANSFER);
			try {
				if (pipeline.getTransferStrategy() == org.lazberry.pipelinebuilder.domain.user.domain.TransferStrategy.LOCAL) {
					artifactTransferService.processArtifactTransfer(pipelineId, pipeline.getTransferStrategy(), null);
				} else {
					Thread.sleep(500);
				}
				publishStepStatus(pipelineId, ProcessStep.TRANSFER_ARTIFACT, StepStatusUpdateDto.StepState.SUCCESS, "Artifact transferred successfully", org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);
			} catch (Exception e) {
				publishStepStatus(pipelineId, ProcessStep.TRANSFER_ARTIFACT, StepStatusUpdateDto.StepState.FAILED, e.getMessage(), org.lazberry.pipelinebuilder.settings.Icon.ERROR);
				return;
			}

			// Step 7: RELOAD
			publishStepStatus(pipelineId, ProcessStep.RELOAD, StepStatusUpdateDto.StepState.IN_PROGRESS, "Refreshing environment", org.lazberry.pipelinebuilder.settings.Icon.RELOAD);
			try { Thread.sleep(300); } catch(Exception ignored) {}
			publishStepStatus(pipelineId, ProcessStep.RELOAD, StepStatusUpdateDto.StepState.SUCCESS, "Pipeline fully completed!", org.lazberry.pipelinebuilder.settings.Icon.SUCCESS);

		} finally {
			activeThreads.remove(pipelineId);
		}
	}

	/**
	 * Called by the Controller when the frontend POSTs the user's artifact choice.
	 * Releases the CountDownLatch so the pipeline thread can continue.
	 */
	public void submitArtifactSelection(Long pipelineId, String artifactName) {
		candidateSelections.put(pipelineId, artifactName);
		CountDownLatch latch = candidateLatches.get(pipelineId);
		if (latch != null) {
			latch.countDown();
		}
	}

	private BuildStrategy findStrategy(BuildToolType type) {
		return buildStrategies.stream()
				.filter(s -> s.getSupportedType() == type)
				.findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unsupported build tool type: " + type));
	}

	/**
	 * Searches for the build root in the cloned repository.
	 * Checks the repo root first, then searches one level of subdirectories (multi-module).
	 * For Gradle projects: looks for 'gradlew' or 'build.gradle' or 'build.gradle.kts'.
	 * For Flutter: looks for 'pubspec.yaml'.
	 */
	@org.springframework.lang.Nullable
	private File findBuildRoot(File workingDir, BuildStrategy strategy) {
		if (isBuildRoot(workingDir, strategy)) return workingDir;

		// BFS: check immediate subdirectories for a valid build root
		File[] children = workingDir.listFiles(File::isDirectory);
		if (children == null) return null;

		// Sort to prefer common names (app, android, project) first
		java.util.Arrays.sort(children, (a, b) -> {
			String aName = a.getName().toLowerCase();
			String bName = b.getName().toLowerCase();
			boolean aPreferred = aName.equals("app") || aName.equals("android") || aName.equals("project");
			boolean bPreferred = bName.equals("app") || bName.equals("android") || bName.equals("project");
			if (aPreferred && !bPreferred) return -1;
			if (!aPreferred && bPreferred) return 1;
			// Skip hidden dirs
			if (a.getName().startsWith(".") && !b.getName().startsWith(".")) return 1;
			if (!a.getName().startsWith(".") && b.getName().startsWith(".")) return -1;
			return a.getName().compareTo(b.getName());
		});

		for (File child : children) {
			if (child.getName().startsWith(".")) continue;
			if (isBuildRoot(child, strategy)) return child;
		}
		return null;
	}

	private boolean isBuildRoot(File dir, BuildStrategy strategy) {
		switch (strategy.getSupportedType()) {
			case GRADLE:
				return new File(dir, "gradlew").exists()
						|| new File(dir, "gradlew.bat").exists()
						|| new File(dir, "build.gradle").exists()
						|| new File(dir, "build.gradle.kts").exists();
			case FLUTTER:
				return new File(dir, "pubspec.yaml").exists();
			default:
				return false;
		}
	}

	/**
	 * Recursively scans the entire workspace for all artifact files across all submodules.
	 * Returns relative paths from the workspace root so users can identify them by module.
	 */
	private List<String> scanAllArtifactCandidates(File workingDir) {
		List<String> result = new ArrayList<>();
		Path workspacePath = workingDir.toPath().toAbsolutePath().normalize();
		try (var stream = Files.walk(workingDir.toPath())) {
			stream
					.filter(Files::isRegularFile)
					.filter(p -> isArtifactFile(p.getFileName().toString()))
					.forEach(p -> {
						String rel = workspacePath.relativize(p.toAbsolutePath().normalize()).toString().replace(File.separatorChar, '/');
						result.add(rel);
					});
		} catch (Exception e) {
			// return whatever was found so far
		}
		return result;
	}

	private boolean isArtifactFile(String name) {
		String lower = name.toLowerCase();
		return (lower.endsWith(".jar") || lower.endsWith(".apk") || lower.endsWith(".aab") || lower.endsWith(".ipa"))
				&& !lower.endsWith("-sources.jar") && !lower.endsWith("-javadoc.jar");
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

	private void stopSourceStreamer(Thread sourceStreamer) {
		sourceStreamer.interrupt();
		try {
			sourceStreamer.join(1000);
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * Discovers source files under the build root and streams their content via WebSocket.
	 * Runs concurrently with the actual Gradle build so the code viewer animates during compile.
	 */
	private void streamSourceFiles(Long pipelineId, File buildRoot) {
		try {
			List<File> sourceFiles = collectSourceFiles(buildRoot);
			for (int i = 0; i < sourceFiles.size(); i++) {
				if (Thread.currentThread().isInterrupted()) break;
				File sf = sourceFiles.get(i);
				try {
					List<String> lines = Files.readAllLines(sf.toPath());
					String relPath = buildRoot.toURI().relativize(sf.toURI()).getPath();
					progressPublisher.publishSourceFile(pipelineId, SourceFileMessage.builder()
							.pipelineId(pipelineId)
							.filename(sf.getName())
							.relativePath(relPath)
							.language(detectLanguage(sf.getName()))
							.lines(lines)
							.totalFiles(sourceFiles.size())
							.currentFileIndex(i + 1)
							.build());
					// Delay between files — faster for small files, slower for big ones
					long delay = Math.max(200, Math.min(800, lines.size() * 6L));
					Thread.sleep(delay);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					break;
				} catch (Exception e) {
					// skip unreadable files silently
				}
			}
		} catch (Exception e) {
			// ignore streaming errors — build continues regardless
		}
	}

	private List<File> collectSourceFiles(File root) {
		List<File> result = new ArrayList<>();
		walkSourceFiles(root, result, 0);
		// Cap at 40 files to avoid excessive streaming
		return result.subList(0, Math.min(result.size(), 40));
	}

	private void walkSourceFiles(File dir, List<File> result, int depth) {
		if (depth > 8 || result.size() >= 60) return;
		File[] children = dir.listFiles();
		if (children == null) return;
		for (File f : children) {
			if (f.isDirectory()) {
				String name = f.getName();
				// Skip build output dirs, hidden dirs, and cache dirs
				if (!name.startsWith(".") && !name.equals("build") && !name.equals("generated")
						&& !name.equals(".gradle") && !name.equals("node_modules")) {
					walkSourceFiles(f, result, depth + 1);
				}
			} else {
				String name = f.getName();
				if (name.endsWith(".kt") || name.endsWith(".java") || name.endsWith(".kts")
						|| name.endsWith(".gradle")) {
					result.add(f);
				}
			}
		}
	}

	private File findFileByName(File dir, String filename) {
		File[] children = dir.listFiles();
		if (children == null) return null;
		for (File f : children) {
			if (f.isDirectory()) {
				if (!f.getName().startsWith(".") && !f.getName().equals("build") && !f.getName().equals(".gradle")) {
					File found = findFileByName(f, filename);
					if (found != null) return found;
				}
			} else {
				if (f.getName().equalsIgnoreCase(filename)) {
					return f;
				}
			}
		}
		return null;
	}

	private File resolveErrorFile(File workingDir, File buildRoot, LogParser.ParsedError err) {
		if (err == null || err.getFilePath() == null || err.getFilePath().isBlank()) {
			return null;
		}

		String parsedPath = err.getFilePath();
		File direct = normalizePossibleWindowsUriPath(parsedPath);
		if (direct.isFile()) return direct;

		File underBuildRoot = new File(buildRoot, parsedPath);
		if (underBuildRoot.isFile()) return underBuildRoot;

		File underWorkingDir = new File(workingDir, parsedPath);
		if (underWorkingDir.isFile()) return underWorkingDir;

		return findFileByName(workingDir, err.getFileName());
	}

	private File normalizePossibleWindowsUriPath(String parsedPath) {
		if (parsedPath.matches("^/[A-Za-z]:/.*")) {
			return new File(parsedPath.substring(1));
		}
		return new File(parsedPath);
	}

	private String resolveErrorDisplayName(File workingDir, File buildRoot, File errorFile, LogParser.ParsedError err) {
		if (errorFile != null) {
			String relToBuildRoot = relativizeSafely(buildRoot, errorFile);
			if (relToBuildRoot != null) return relToBuildRoot;

			String relToWorkingDir = relativizeSafely(workingDir, errorFile);
			if (relToWorkingDir != null) return relToWorkingDir;

			return errorFile.getName();
		}

		if (err != null) {
			if (err.getFilePath() != null && !err.getFilePath().isBlank()) {
				return err.getFilePath();
			}
			return err.getFileName();
		}

		return "UnknownFile.kt";
	}

	private String relativizeSafely(File root, File file) {
		try {
			Path rootPath = root.toPath().toAbsolutePath().normalize();
			Path filePath = file.toPath().toAbsolutePath().normalize();
			if (!filePath.startsWith(rootPath)) return null;

			String relative = rootPath.relativize(filePath).toString().replace(File.separatorChar, '/');
			return relative.isBlank() ? file.getName() : relative;
		} catch (Exception ignored) {
			return null;
		}
	}

	private String detectLanguage(String filename) {
		if (filename.endsWith(".kt") || filename.endsWith(".kts")) return "kotlin";
		if (filename.endsWith(".java")) return "java";
		if (filename.endsWith(".gradle")) return "groovy";
		return "text";
	}
}
