package org.lazberry.rehearsal.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The parts that need no server. The rest is checked against a real one, since it is about processes and their files. */
class DeployTest {
	private static final String ON = "[16:51:24 INFO]: [Shop] Enabling My_Shop v2.0", OFF = "[16:51:25 INFO]: [Shop] Disabling My_Shop v2.0";

	@Test
	void knowsWhetherAPluginRuns() {
		assertTrue(Deploy.started(List.of(ON), "My Shop"));
		assertFalse(Deploy.started(List.of(ON, OFF), "My Shop"));
		assertFalse(Deploy.started(List.of("[16:51:24 INFO]: [X] Enabling My_Shop_Addon v2.0"), "My Shop"));
		// The server's own end is not the plugin's failure.
		assertTrue(Deploy.started(List.of(ON, "[16:52:00 INFO]: Stopping server", OFF), "My Shop"));
	}

	@Test
	void hashesNoticeEveryChange(@TempDir Path folder) throws Exception {
		Files.createDirectories(folder.resolve("a/empty"));
		Files.writeString(folder.resolve("a/x.yml"), "1");
		String before = Hashes.folder(folder);
		assertEquals(before, Hashes.folder(folder));
		Files.writeString(folder.resolve("a/x.yml"), "2");
		assertNotEquals(before, Hashes.folder(folder));
		Files.writeString(folder.resolve("a/x.yml"), "1");
		Files.delete(folder.resolve("a/empty"));
		assertNotEquals(before, Hashes.folder(folder));
	}
}
