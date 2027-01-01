package org.lazberry.rehearsal.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The parts that need neither Linux nor a server. */
class BackupsTest {
	private static final long HOUR = 3_600_000, NOW = 1_800_000_000_000L;

	@Test
	void knowsWhenOneIsDue() {
		assertTrue(Backups.due(NOW, 0, 6, false, 0), "the first");
		assertFalse(Backups.due(NOW, NOW - 5 * HOUR, 6, true, NOW));
		assertTrue(Backups.due(NOW, NOW - 6 * HOUR, 6, true, NOW));
		assertTrue(Backups.due(NOW, NOW - 6 * HOUR, 6, false, NOW - 5 * HOUR), "it ran since");
		assertFalse(Backups.due(NOW, NOW - 60 * HOUR, 6, false, NOW - 61 * HOUR), "nothing new");
	}

	@Test
	void listsAndDeletesOnlyItsOwn(@TempDir Path folder) throws Exception {
		Path server = Files.createDirectory(folder.resolve("main")), home = Files.createDirectory(folder.resolve("main-backups"));
		var backups = new Backups(new GameServer(new GameServer.Entry("a", "Main", server.toString(), "java", "stop", false, 0, 0), folder.resolve("run")), this);
		assertEquals(0, backups.last());
		String auto = "1700000000000-auto-12.tar.zst", manual = "1700000600000-manual-12.tar.gz", before = "1700000900000-before";
		for (String name : List.of(auto, manual, manual + ".part", "notes.txt")) Files.writeString(home.resolve(name), "x");
		Files.createDirectories(home.resolve(before).resolve("world"));
		Files.writeString(home.resolve(before).resolve("world/level.dat"), "x");
		assertEquals(List.of(before, manual, auto), backups.list().stream().map(Backups.Item::file).toList());

		backups.delete(before);
		assertFalse(Files.exists(home.resolve(before)));
		backups.delete(auto);
		assertEquals(1700000600000L, backups.last());
		for (String name : List.of("notes.txt", "../main", "..", "", auto)) assertThrows(IOException.class, () -> backups.delete(name), name);
		assertThrows(IOException.class, () -> backups.restore("../main"));
		assertTrue(Files.exists(server) && Files.exists(home.resolve("notes.txt")));
	}
}
