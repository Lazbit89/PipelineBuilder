package org.lazberry.pipelinebuilder.domain.pipeline.strategy;

import jakarta.annotation.Nullable;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;
import org.springframework.stereotype.Component;

import java.io.File;

@Component
public class GradleBuildStrategy implements BuildStrategy {

	@Override
	public BuildToolType getSupportedType() {
		return BuildToolType.GRADLE;
	}

	@Override
	public String getCleanCommand() {
		boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
		return isWindows ? "gradlew.bat clean --no-build-cache" : "./gradlew clean --no-build-cache";
	}

	@Override
	public String getBuildCommand() {
		boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
		return isWindows ? "gradlew.bat assembleRelease" : "./gradlew assembleRelease";
	}

	@Override
	public @Nullable File findArtifact(File workingDir) {
		File apkDir = new File(workingDir, "app/build/outputs/apk/release");
		File[] files = apkDir.listFiles();
		if (apkDir.exists() && files != null) {
			for (File file : files) {
				if (file.getName().endsWith(".apk")) return file;
			}
		}
		return null;
	}
}
