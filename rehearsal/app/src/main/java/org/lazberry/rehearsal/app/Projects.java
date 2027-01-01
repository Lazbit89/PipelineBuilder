package org.lazberry.rehearsal.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Gradle projects on this computer, and the Java that can run their Gradle. */
final class Projects {
	/** @param gradle its version, empty without a wrapper; @param used when it was last worked on */
	record Project(String folder, String name, String gradle, long used) {}

	/** @param home the folder with bin; @param version the feature version, like 21 */
	record Java(Path home, int version) {}

	private static final Set<String> SKIPPED = Set.of("AppData", "node_modules", "build", "out", "target", "src");
	private static final Pattern DISTRIBUTION = Pattern.compile("gradle-(\\d+(?:\\.\\d+)*)"), RELEASE = Pattern.compile("JAVA_VERSION=\"(?:1\\.)?(\\d+)");

	static boolean isProject(Path folder) {
		return Files.exists(folder.resolve("settings.gradle.kts")) || Files.exists(folder.resolve("settings.gradle"))
				|| Files.exists(folder.resolve("build.gradle.kts")) || Files.exists(folder.resolve("build.gradle"));
	}

	static Path wrapper(Path folder) { return folder.resolve("gradle").resolve("wrapper").resolve("gradle-wrapper.jar"); }

	static Project read(Path folder) {
		String gradle = "";
		try {
			var version = DISTRIBUTION.matcher(Files.readString(wrapper(folder).resolveSibling("gradle-wrapper.properties")));
			if (Files.exists(wrapper(folder)) && version.find()) gradle = version.group(1);
		} catch (IOException e) {
			// Building says what is missing.
		}
		long used = 0;
		// IntelliJ writes the first when a project is open, Gradle the second when it builds.
		for (String sign : List.of(".idea/workspace.xml", ".gradle", "")) used = Math.max(used, folder.resolve(sign).toFile().lastModified());
		return new Project(folder.toString(), String.valueOf(folder.getFileName()), gradle, used);
	}

	/** @return the last used first */
	static List<Project> find(Path root) throws IOException {
		var found = new ArrayList<Project>();
		Files.walkFileTree(root, EnumSet.noneOf(java.nio.file.FileVisitOption.class), 7, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
				String name = String.valueOf(folder.getFileName());
				if (!folder.equals(root) && (name.startsWith(".") || SKIPPED.contains(name))) return FileVisitResult.SKIP_SUBTREE;
				if (!isProject(folder)) return FileVisitResult.CONTINUE;
				found.add(read(folder));
				return FileVisitResult.SKIP_SUBTREE; // what is inside belongs to it
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }
		});
		found.sort(Comparator.comparingLong(Project::used).reversed());
		return found;
	}

	/** The newest Java this version of Gradle runs on, from Gradle's compatibility table. */
	static int newestJava(String gradle) {
		String[] parts = gradle.split("\\.");
		int version = Integer.parseInt(parts[0]) * 100 + (parts.length > 1 ? Integer.parseInt(parts[1]) : 0);
		int[][] table = {{904, 26}, {901, 25}, {814, 24}, {810, 23}, {808, 22}, {805, 21}, {803, 20}, {706, 19}, {705, 18}, {703, 17}, {700, 16}};
		for (int[] row : table) if (version >= row[0]) return row[1];
		return 15;
	}

	/** @param all in order of preference; @return null when none fits */
	static Java fitting(String gradle, List<Java> all) {
		int newest = newestJava(gradle), oldest = gradle.startsWith("9.") || gradle.matches("\\d\\d.*") ? 17 : 8;
		var fit = all.stream().filter(java -> java.version >= oldest && java.version <= newest).toList();
		if (fit.isEmpty()) return null;
		return fit.getFirst() == all.getFirst() ? fit.getFirst() : fit.stream().max(Comparator.comparingInt(Java::version)).get();
	}

	/** JAVA_HOME first, then the usual places. */
	static List<Java> installed() {
		var homes = new ArrayList<Path>();
		if (System.getenv("JAVA_HOME") != null && !System.getenv("JAVA_HOME").isBlank()) homes.add(new File(System.getenv("JAVA_HOME").replace("\"", "")).toPath());
		String user = System.getProperty("user.home"), programs = System.getenv("ProgramFiles");
		var places = new ArrayList<>(List.of(Path.of(user, ".jdks"), Path.of(user, ".gradle", "jdks")));
		if (programs != null) for (String maker : List.of("Java", "Eclipse Adoptium", "Microsoft", "Amazon Corretto", "Zulu", "BellSoft")) places.add(Path.of(programs, maker));
		for (Path place : places) {
			File[] inside = place.toFile().listFiles(File::isDirectory);
			if (inside != null) for (File home : inside) homes.add(home.toPath());
		}
		var all = new ArrayList<Java>();
		for (Path home : homes) {
			// A Java without the compiler cannot build.
			if (!Files.exists(home.resolve("bin").resolve("javac.exe")) && !Files.exists(home.resolve("bin").resolve("javac"))) continue;
			try {
				var version = RELEASE.matcher(Files.readString(home.resolve("release")));
				if (version.find()) all.add(new Java(home, Integer.parseInt(version.group(1))));
			} catch (IOException | RuntimeException e) {
				// Not one we can use.
			}
		}
		return all;
	}

	private Projects() {}
}
