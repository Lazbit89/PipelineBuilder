package org.lazberry.rehearsal.tools;

import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InventoryViewTest {
	@Test
	void showsEverySlotOnce() {
		assertEquals(IntStream.rangeClosed(0, 40).boxed().toList(), IntStream.range(0, 54).map(InventoryView::realSlot).filter(slot -> slot >= 0).sorted().boxed().toList());
		assertEquals(39, InventoryView.realSlot(45));
		assertEquals(36, InventoryView.realSlot(48));
	}
}
