package org.lazberry.rehearsal.tools;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class WhenTest {
	private static final LocalDate TODAY = LocalDate.of(2027, 1, 2);

	private static long before(int year, int month, int day, int hour, int minute) {
		return LocalDateTime.of(year, month, day, hour, minute).atZone(When.ZONE).toInstant().toEpochMilli() - 1;
	}

	@Test
	void readsWhatAdminsType() {
		assertEquals(before(2027, 1, 3, 0, 0), When.until("1-2", null, TODAY));
		assertEquals(before(2026, 12, 25, 0, 0), When.until("12-24", null, TODAY), "last year's");
		assertEquals(before(2026, 12, 24, 17, 0), When.until("2026.12.24", "16시", TODAY));
		assertEquals(before(2026, 12, 25, 0, 0), When.until("12/24", "23", TODAY));
		assertEquals(before(2026, 12, 24, 16, 31), When.until("12-24", "16:30", TODAY));
		for (String wrong : new String[]{"", "24", "13-40", "a-b", "1-2-3-4"}) assertThrows(IllegalArgumentException.class, () -> When.until(wrong, null, TODAY), wrong);
		for (String wrong : new String[]{"", "25", "1:2:3", "x"}) assertThrows(IllegalArgumentException.class, () -> When.until("1-2", wrong, TODAY), wrong);
	}
}
