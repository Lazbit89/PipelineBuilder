package org.lazberry.rehearsal.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class BuildTest {
	private static List<Build.Problem> problems(String log) { return Build.problems(log.lines().toList()); }

	@Test
	void readsJavaErrorsOnce(@TempDir Path folder) throws IOException {
		Path file = folder.resolve("My Plugin.java");
		Files.writeString(file, "a\nb\n\tsorted.sort(x);\nd\n");
		var found = problems("""
				> Task :app:compileJava
				%1$s:2: warning: [deprecation] old() is deprecated
				b
				^
				%1$s:3: error: cannot find symbol
				\tsorted.sort(x);
				\t            ^
				  symbol:   variable x
				  location: class My
				1 error
				1 warning
				> Task :app:compileJava FAILED

				* What went wrong:
				Execution failed for task ':app:compileJava'.
				> Compilation failed; see the compiler output below.
				  %1$s:3: error: cannot find symbol
				  \tsorted.sort(x);
				  \t            ^
				    symbol:   variable x
				  1 error
				""".formatted(file));
		assertEquals(2, found.size());
		var error = found.getFirst(); // although the warning came first
		assertTrue(error.error());
		assertEquals(3, error.line());
		assertEquals(14, error.column());
		assertEquals("cannot find symbol\nsymbol: variable x\nlocation: class My", error.message());
		assertEquals(List.of("a", "b", "\tsorted.sort(x);", "d"), error.code());
		assertEquals(1, error.first());
	}

	@Test
	void readsOtherCompilers() {
		var korean = problems("C:\\a\\B.java:7: 오류: ';'이(가) 필요합니다\n\tint a\n\t     ^\n오류 1개").getFirst();
		assertEquals("';'이(가) 필요합니다", korean.message());
		assertTrue(korean.error());
		var kotlin = problems("w: file:///C:/a/B.kt:2:1 unused\ne: file:///C:/a%20b/B.kt:12:5 Unresolved reference 'x'.").getFirst();
		assertEquals(Path.of("C:/a b/B.kt").toString(), kotlin.file());
		assertEquals(12, kotlin.line());
		assertEquals(5, kotlin.column());
		var script = problems("* Where:\nBuild file 'C:\\a\\build.gradle' line: 4\n\n* What went wrong:\nCould not find method foo()\n\n* Try:\n> x").getFirst();
		assertEquals("C:\\a\\build.gradle", script.file());
		assertEquals("Could not find method foo()", script.message());
		assertEquals(1, problems("e: file:///C:/a/build.gradle.kts:4:1 Unresolved\n* Where:\nBuild file '" + Path.of("C:/a/build.gradle.kts") + "' line: 4\n\n* What went wrong:\nScript compilation error:").size());
	}

	@Test
	void picksAJavaThatGradleRunsOn() {
		var v25 = new Projects.Java(Path.of("25"), 25);
		var v17 = new Projects.Java(Path.of("17"), 17);
		var v21 = new Projects.Java(Path.of("21"), 21);
		var all = List.of(v25, v17, v21);
		assertEquals(v25, Projects.fitting("9.4.1", all));
		assertEquals(v21, Projects.fitting("8.14", all));
		assertEquals(v17, Projects.fitting("7.6.1", all));
		assertEquals(v17, Projects.fitting("8.8", List.of(v17, v21, v25))); // JAVA_HOME, when it fits
		assertNull(Projects.fitting("7.6.1", List.of(v25)));
	}

	@Test
	void knowsPlugins(@TempDir Path folder) throws IOException {
		Path jar = folder.resolve("a.jar");
		try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
			zip.putNextEntry(new ZipEntry("plugin.yml"));
			zip.write("main: a.B\nname: 'Shop' # ours\nversion: 1.2.0\ncommands:\n  shop:\n    name: x\n".getBytes());
		}
		var read = Build.read(jar.toFile());
		assertEquals("Shop", read.plugin());
		assertEquals("1.2.0", read.version());
		assertEquals("paper", read.platform());
	}

	@Test
	void findsProjectsButNotTheirParts(@TempDir Path home) throws IOException {
		for (String file : List.of("work/Shop/settings.gradle.kts", "work/Shop/paper/build.gradle.kts", "AppData/x/settings.gradle", ".cache/y/build.gradle")) {
			Files.createDirectories(home.resolve(file).getParent());
			Files.writeString(home.resolve(file), "");
		}
		assertEquals(List.of("Shop"), Projects.find(home).stream().map(Projects.Project::name).toList());
	}

	@Test
	void findsTheSourceOfAnError(@TempDir Path home) throws IOException {
		for (String file : List.of("Shop/src/main/java/a/b/Shop.java", "Shop/other/src/main/java/a/c/Shop.java", "Shop/build/generated/a/b/Price.java", "Old/src/a/b/Shop.java")) {
			Path path = home.resolve(file);
			Files.createDirectories(path.getParent());
			Files.writeString(path, "// " + file + "\npackage " + (file.contains("/c/") ? "a.c" : "a.b") + ";\nclass X {\n\tint x;\n}\n");
		}
		var found = Sources.find(List.of(new Sources.Frame("java.lang.Thread", "Thread.java", 9), new Sources.Frame("a.c.Shop", "Shop.java", 4), new Sources.Frame("a.b.Shop$Item", "Shop.java", 99), new Sources.Frame("a.b.Price", "Price.java", 1)),
				List.of(home.resolve("Gone").toString(), home.resolve("Shop").toString(), home.resolve("Old").toString()));
		assertEquals(List.of(1, 2), found.stream().map(Sources.Place::frame).toList()); // neither Java's own nor made by the build
		assertEquals(Path.of("other/src/main/java/a/c/Shop.java").toString(), found.getFirst().path());
		assertEquals("\tint x;", found.getFirst().code().get(4 - found.getFirst().first()));
		assertEquals("Shop", found.getLast().project());
		assertTrue(found.getLast().code().isEmpty());
	}
}
