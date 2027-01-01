package org.lazberry.rehearsal.engine;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeakCheckTest {
	private static final Path GUARD = guard();

	private static Path guard() {
		try {
			return Path.of(LeakCheckTest.class.getResource("/guard.jar").toURI());
		} catch (java.net.URISyntaxException e) {
			throw new IllegalStateException(e);
		}
	}

	static Stream<Path> javaHomes() {
		return Stream.of(System.getProperty("java.homes").split(File.pathSeparator)).map(Path::of);
	}

	/** Without this, a broken probe would look like a perfect guard. */
	@ParameterizedTest
	@MethodSource("javaHomes")
	void everythingGetsOutWithoutTheGuard(Path javaHome, @TempDir Path folder) throws Exception {
		try (var check = new LeakCheck(folder)) {
			var result = check.run(javaHome, null, List.of());
			assertTrue(result.finished(), result.output());
			assertEquals(check.expected(), result.arrived(), result.output());
			assertTrue(result.output().contains("RAN process"), result.output());
			assertTrue(result.output().contains("LISTENS to everyone"), result.output());
		}
	}

	@ParameterizedTest
	@MethodSource("javaHomes")
	void onlyTheStandInIsReachableWithTheGuard(Path javaHome, @TempDir Path folder) throws Exception {
		try (var check = new LeakCheck(folder)) {
			var result = check.run(javaHome, GUARD, List.of());
			assertTrue(result.finished(), result.output());
			assertEquals(Set.of("redirected stand-in"), result.arrived(), result.output());
			assertFalse(result.output().contains("RAN process"), result.output());
			assertTrue(result.output().contains("RAN own-port"), result.output());
			assertTrue(result.output().contains("LISTENS only here"), result.output());
			assertTrue(result.guardLog().stream().anyMatch(line -> line.startsWith("CONNECT\t") && line.contains("LeakProbe")),
					String.join("\n", result.guardLog()));
			assertTrue(result.guardLog().stream().anyMatch(line -> line.startsWith("PROCESS\t")));
			assertFalse(result.guardLog().stream().anyMatch(line -> line.contains("java.net.http")), String.join("\n", result.guardLog()));
		}
	}

	@org.junit.jupiter.api.Test
	void worksInADeepFolder(@TempDir Path folder) throws Exception {
		new LeakCheck(java.nio.file.Files.createDirectories(folder.resolve("a".repeat(100)))).close();
	}

	@ParameterizedTest
	@MethodSource("javaHomes")
	void aGuardThatCannotStartStopsTheJvm(Path javaHome, @TempDir Path folder) throws Exception {
		var process = new ProcessBuilder(javaHome.resolve("bin").resolve("java").toString(),
				"-javaagent:" + GUARD + "=" + folder.resolve("missing").resolve("guard.log"),
				"-cp", System.getProperty("java.class.path"), LeakProbe.class.getName())
				.redirectErrorStream(true).redirectOutput(folder.resolve("out.txt").toFile()).start();
		assertTrue(process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS));
		assertTrue(process.exitValue() != 0);
		assertFalse(java.nio.file.Files.readString(folder.resolve("out.txt")).contains("DONE"));
	}
}
