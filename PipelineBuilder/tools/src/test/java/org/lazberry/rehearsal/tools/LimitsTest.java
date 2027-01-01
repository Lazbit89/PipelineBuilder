package org.lazberry.rehearsal.tools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LimitsTest {
	@TempDir Path folder;

	@Test
	void survivesARestart() throws Exception {
		Path file = folder.resolve("limits.json");
		assertEquals(Map.of(), Limits.read(file));
		var limits = Map.of(new UUID(1, 2), Set.of(Limits.Limit.MOVE, Limits.Limit.ITEMS));
		Limits.write(file, limits);
		assertEquals(limits, Limits.read(file));
	}

	@Test
	void skipsWhatItDoesNotKnow() throws Exception {
		Path file = Files.writeString(folder.resolve("limits.json"), "{\"" + new UUID(1, 2) + "\":[\"FLY\",\"MOVE\"],\"" + new UUID(3, 4) + "\":[\"FLY\"]}");
		assertEquals(Map.of(new UUID(1, 2), Set.of(Limits.Limit.MOVE)), Limits.read(file));
	}

	@Test
	void recordsReadWell() {
		assertEquals("§c막음: 이동 §72027-01-02 10:00", Words.korean("§cBlocked: Move §72027-01-02 10:00"));
		assertEquals("§a허용: 사용, 부수기, 공격", Words.korean("§aAllowed: Use, break and attack"));
	}
}
