package org.lazberry.rehearsal.engine;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VerdictTest {
	private static final PluginJar PLUGIN = new PluginJar(Path.of("Quest-2.jar"), "Quest", "2", false);

	private static Run run(double mspt, double heap, long startup, List<String> console, List<String> blocked) {
		return new Run(null, startup, new Run.Metrics(Map.of("Quest", true, "TAB", true), 20, mspt, mspt, 10, heap, 0),
				console.isEmpty() ? List.of() : ConsoleLog.problems(console), blocked, List.of("db t id int NO"));
	}

	private static Run calm() { return run(5, 500, 20_000, List.of(), List.of()); }

	private static Verdict.Level level(Run before, Run after) { return Verdict.of(before, after, PLUGIN, PLUGIN, 180).level(); }

	@Test
	void comparesTheNumbers() {
		assertEquals(Verdict.Level.PASS, level(calm(), calm()));
		assertEquals(Verdict.Level.PASS, level(run(1, 500, 20_000, List.of(), List.of()), run(2.5, 500, 20_000, List.of(), List.of())));
		assertEquals(Verdict.Level.CAUTION, level(calm(), run(8, 500, 20_000, List.of(), List.of())));
		assertEquals(Verdict.Level.DANGER, level(calm(), run(50, 500, 20_000, List.of(), List.of())));
		assertEquals(Verdict.Level.CAUTION, level(calm(), run(5, 701, 20_000, List.of(), List.of())));
		assertEquals(Verdict.Level.CAUTION, level(calm(), run(5, 500, 31_000, List.of(), List.of())));
	}

	@Test
	void aBrokenBaselineIsNoVerdict() {
		assertEquals(Verdict.Level.UNKNOWN, level(new Run("stopped", 0, null, List.of(), List.of(), List.of()), calm()));
		assertEquals(Verdict.Level.DANGER, level(calm(), new Run("stopped", 0, null, List.of(), List.of(), List.of())));
	}

	@Test
	void onlyNewErrorsCount() {
		var old = List.of("[10:00:00 ERROR]: [Quest] slow save 12ms", "[10:00:01 INFO]: ok");
		assertEquals(Verdict.Level.PASS, level(run(5, 500, 20_000, old, List.of()),
				run(5, 500, 20_000, List.of("[11:22:33 ERROR]: [Quest] slow save 99ms"), List.of())));
		assertEquals(Verdict.Level.DANGER, level(calm(), run(5, 500, 20_000, List.of(
				"[10:00:00 ERROR]: Could not pass event", "java.lang.NullPointerException: x", "\tat a.B.c(B.java:88) ~[Quest-2.jar:?]"), List.of())));
		assertEquals(Verdict.Level.DANGER, level(calm(), run(5, 500, 20_000, List.of("[10:00:00 WARN]: [Quest] java.lang.IllegalStateException: x"), List.of())));
		assertEquals(Verdict.Level.CAUTION, level(calm(), run(5, 500, 20_000, List.of("[10:00:00 ERROR]: [TAB] no"), List.of())));
		assertEquals(Verdict.Level.PASS, level(calm(), run(5, 500, 20_000, List.of("[10:00:00 WARN]: [Quest] just saying"), List.of())));
	}

	@Test
	void aConnectionIsNewByCallerAndPortNotByAddress() {
		var before = run(5, 500, 20_000, List.of(), List.of("CONNECT\t1.1.1.1:443\tQuest-1.jar a.B"));
		assertEquals(Verdict.Level.PASS, level(before, run(5, 500, 20_000, List.of(), List.of("CONNECT\t2.2.2.2:443\tQuest-2.jar a.B"))));
		assertEquals(Verdict.Level.CAUTION, level(before, run(5, 500, 20_000, List.of(), List.of("CONNECT\t1.1.1.1:6379\tQuest-2.jar a.B"))));
		assertEquals(Verdict.Level.PASS, level(before, run(5, 500, 20_000, List.of(), List.of("CONNECT\t1.1.1.1:443\tTAB.jar x.Y", "CONNECT\t1.1.1.1:443\tQuest-2.jar q.bstats.MetricsBase"))));
	}

	@Test
	void aChangedTableIsACaution() {
		Run calm = calm();
		assertEquals(Verdict.Level.CAUTION, level(calm, new Run(null, 20_000, calm.metrics(), List.of(), List.of(),
				List.of("db t id int NO", "db t coins int NO"))));
	}
}
