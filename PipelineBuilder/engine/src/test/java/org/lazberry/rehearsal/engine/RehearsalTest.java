package org.lazberry.rehearsal.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rehearses on a real Paper server: {@code ./gradlew test -Pserver=<folder with paper.jar>}. */
@EnabledIfSystemProperty(named = "server", matches = ".+")
class RehearsalTest {
	@TempDir Path folder;

	@ParameterizedTest
	@CsvSource({
			"fine, '', PASS",
			"throws, '', DANGER",
			"disables-itself, '', DANGER",
			"fine, NotInstalled, DANGER",
			"pretends, '', DANGER",
			"slow, '', DANGER"})
	void judgesTheNewVersion(String mode, String depend, Verdict.Level expected) throws Exception {
		Path server = server();
		var before = hashes(server);
		Path next = jar(folder.resolve("Fixture-2.jar"), mode, "2", depend);

		var result = Rehearsal.run(config(server), next, false, null, step -> {});

		System.out.println(mode + " " + depend + " -> " + result.verdict());
		assertEquals(expected, result.verdict().level(), result.verdict().toString());
		assertEquals(before, hashes(server), "the original changed");
		assertTrue(Files.exists(result.folder().resolve("result.json")));
		try (var left = Files.list(folder.resolve("work"))) {
			assertEquals(Set.of(".lock", "results"), left.map(path -> path.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
		}
	}

	@Test
	void refusesWhileTheOriginalRuns() throws Exception {
		Path server = server();
		Path lock = Files.createDirectories(server.resolve("world")).resolve("session.lock");
		Files.writeString(lock, "x");
		// Another JVM must hold it: a JVM cannot see its own locks as taken.
		Path holder = folder.resolve("Hold.java");
		Files.writeString(holder, """
				class Hold { public static void main(String[] a) throws Exception {
				  var c = java.nio.channels.FileChannel.open(java.nio.file.Path.of(a[0]), java.nio.file.StandardOpenOption.WRITE);
				  c.lock(); System.out.println("held"); System.in.read(); } }""");
		var process = new ProcessBuilder(java(), holder.toString(), lock.toString()).start();
		try {
			assertEquals("held", process.inputReader().readLine());
			var stop = assertThrows(Stop.class, () -> Rehearsal.run(config(server), jar(folder.resolve("n.jar"), "fine", "2", ""), false, null, step -> {}));
			assertTrue(stop.getMessage().contains("is running"), stop.getMessage());
		} finally {
			process.destroyForcibly().waitFor();
		}
	}

	private Path server() throws IOException {
		Path server = folder.resolve("server");
		Clone.copy(Path.of(System.getProperty("server")), server, Set.of("logs"));
		jar(Files.createDirectories(server.resolve("plugins")).resolve("Fixture-1.jar"), "fine", "1", "");
		return server;
	}

	private Config config(Path server) {
		return new Config(server.toString(), java(), "paper.jar", List.of("-Xms256M", "-Xmx768M"), folder.resolve("work").toString(), 120, 3, 5, 256, null, null);
	}

	private static String java() {
		return Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
	}

	private static Path jar(Path file, String mode, String version, String depend) throws IOException {
		String type = "org/lazberry/rehearsal/engine/FixturePlugin.class";
		try (var jar = new JarOutputStream(Files.newOutputStream(file)); var code = RehearsalTest.class.getResourceAsStream("/" + type)) {
			for (var entry : Map.of(type, code.readAllBytes(), "mode.txt", mode.getBytes(), "plugin.yml",
					"name: Fixture\nversion: '%s'\nmain: org.lazberry.rehearsal.engine.FixturePlugin\napi-version: '1.21'\ndepend: [%s]\n"
							.formatted(version, depend).getBytes()).entrySet()) {
				jar.putNextEntry(new ZipEntry(entry.getKey()));
				jar.write(entry.getValue());
			}
		}
		return file;
	}

	private static Map<String, String> hashes(Path folder) throws Exception {
		var hashes = new TreeMap<String, String>();
		try (var files = Files.walk(folder)) {
			for (Path file : files.filter(Files::isRegularFile).toList())
				hashes.put(folder.relativize(file).toString(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
		}
		return hashes;
	}
}
