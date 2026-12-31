package org.lazberry.rehearsal.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WordsTest {
	@Test
	void fillsTheBlanks() {
		assertEquals("§a복구: 아이템", Words.korean("§aRestore: Items"));
		assertEquals("서버에서 밴되었습니다. (2027-01-08 10:00까지)\n사유: 도배", Words.korean("You are banned from the server. (until 2027-01-08 10:00)\nReason: 도배"));
		assertEquals("§f추방", Words.korean("§fKick"));
		assertEquals("Steve", Words.korean("Steve"));
	}
}
