package org.lazberry.rehearsal.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

class PerformanceTest {
	@Test
	void joinsMinutesAndLags(@TempDir Path folder) throws Exception {
		var day = LocalDate.of(2026, 12, 31);
		long now = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), at = now - 600_000;
		assertEquals(0, Performance.read(folder, 24, now).points().size());
		String minute = "{\"t\":%d,\"tps\":20,\"mspt\":%d,\"worst\":%d,\"cpu\":5,\"memory\":100,\"maxMemory\":1024,\"players\":1,\"threads\":[[\"Server thread\",3.5]]}\n";
		Files.writeString(folder.resolve(day.minusDays(1) + ".jsonl"), minute.formatted(now - 23 * 3_600_000L, 1, 1) + minute.formatted(now - 25 * 3_600_000L, 1, 1));
		Files.writeString(folder.resolve(day + ".jsonl"), minute.formatted(at, 10, 20) + minute.formatted(at + 60_000, 30, 400)
				+ "{\"t\":" + (at + 1000) + ",\"lag\":10000,\"stuck\":true}\n{\"t\":" + (at + 5000) + ",\"lag\":300}\n{\"t\":" + (at + 1001) + ",\"lag\":15000}\n"
				+ "{\"t\":" + (at + 120_000) + ",\"cpu\":1,\"memory\":1,\"maxMemory\":1024,\"players\":0,\"threads\":[]}\n{\"t\":1");
		var report = Performance.read(folder, 24, now);
		assertEquals(2, report.points().size());
		var joined = report.points().getLast();
		assertEquals(20, joined.mspt());
		assertEquals(400, joined.worst());
		assertEquals(2, report.lags().size());
		assertEquals(300, report.lags().getFirst().get("lag").getAsInt());
		assertEquals(15000, report.lags().getLast().get("lag").getAsInt());
		var paused = Performance.read(folder, 1, now).points();
		assertEquals(3, paused.size());
		assertNull(paused.getLast().mspt());
	}
}
