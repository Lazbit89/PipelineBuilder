package org.lazberry.rehearsal.engine;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** The rest is checked against a real server. */
class LiveTest {
	@Test
	void believesOnlyTheServersOwnNewAnswer() {
		String old = "[16:51:24 INFO]: Saved the game\n";
		byte[] console = (old + "[16:51:25 INFO]: <Steve> Saved the game\n[16:51:25 INFO]: [Steve: Saved the game]\n").getBytes(StandardCharsets.UTF_8);
		assertEquals("Saved the game", Live.answer(console, 0, "Saved the game"));
		assertNull(Live.answer(console, old.length(), "Saved the game"));
		// Emptied since: everything in it is new.
		assertEquals("Saved the game", Live.answer(console, 100_000, "Saved the game"));
	}
}
