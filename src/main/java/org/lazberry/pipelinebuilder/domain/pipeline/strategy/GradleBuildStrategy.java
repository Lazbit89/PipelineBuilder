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
		String javaHome = System.getProperty("java.home");
		String javaHomeOpt = (javaHome != null && !javaHome.isBlank()) ? " -Dorg.gradle.java.home=\"" + javaHome + "\"" : "";
		return isWindows ? "gradlew.bat clean --no-build-cache" + javaHomeOpt : "./gradlew clean --no-build-cache" + javaHomeOpt;
	}

	/**
	 * Uses the universal 'build' Gradle task which works for both Android (assembleDebug/Release)
	 * and standard JVM/Kotlin projects (jar, compileKotlin, etc.).
	 */
	@Override
	public String getBuildCommand() {
		boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
		String javaHome = System.getProperty("java.home");
		String javaHomeOpt = (javaHome != null && !javaHome.isBlank()) ? " -Dorg.gradle.java.home=\"" + javaHome + "\"" : "";
		return isWindows ? "gradlew.bat build" + javaHomeOpt : "./gradlew build" + javaHomeOpt;
	}

	@Override
	public @Nullable File findArtifact(File workingDir) {
		// Android APK
		File apkDir = new File(workingDir, "app/build/outputs/apk/release");
		File artifact = findByExtension(apkDir, ".apk");
		if (artifact != null) return artifact;

		// Android APK debug
		File apkDebugDir = new File(workingDir, "app/build/outputs/apk/debug");
		artifact = findByExtension(apkDebugDir, ".apk");
		if (artifact != null) return artifact;

		// JVM jar / shadow jar
		File libsDir = new File(workingDir, "build/libs");
		artifact = findByExtension(libsDir, ".jar");
		if (artifact != null) return artifact;

		// AAR (Android Library)
		File aarDir = new File(workingDir, "build/outputs/aar");
		artifact = findByExtension(aarDir, ".aar");
		if (artifact != null) return artifact;

		return null;
	}

	private @Nullable File findByExtension(File dir, String ext) {
		if (!dir.exists()) return null;
		File[] files = dir.listFiles();
		if (files == null) return null;
		for (File f : files) {
			if (f.getName().endsWith(ext)) return f;
		}
		return null;
	}
}
