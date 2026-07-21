package org.lazberry.pipelinebuilder.domain.pipeline.strategy;

import jakarta.annotation.Nullable;
import org.lazberry.pipelinebuilder.domain.user.domain.BuildToolType;

import java.io.File;

public class FlutterBuildStrategy implements BuildStrategy {

	@Override
	public String getCleanCommand() {
		return "flutter clean";
	}

	@Override
	public BuildToolType getSupportedType() {
		return BuildToolType.FLUTTER;
	}

	@Override
	public String getBuildCommand() {
		return "flutter build apk --release";
	}

	@Nullable
	@Override
	public File findArtifact(File workingDir) {
		File apkFile = new File(workingDir, "build/app/outputs/flutter-apk/app-release.apk");
		return apkFile.exists() ? apkFile : null;
	}
}
