package org.lazberry.rehearsal.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** What the two runs say about the new version. */
record Verdict(Level level, List<String> reasons, List<String> unchecked) {
	enum Level {
		PASS("통과"), CAUTION("주의"), DANGER("위험"), UNKNOWN("판정 불가");

		final String label;

		Level(String label) { this.label = label; }
	}

	/** How the reason starts when the new version changes the databases. */
	static final String SCHEMA = "DB 구조를 바꿈";

	/** @param replaced the version now on the server, or null for a new plugin; @param measured seconds */
	static Verdict of(Run before, Run after, PluginJar replaced, PluginJar candidate, int measured) {
		var unchecked = new ArrayList<String>();
		String connections = names(before, false);
		String programs = names(before, true);
		if (!connections.isEmpty()) unchecked.add("외부 연결이 막혀 확인하지 못한 곳: " + connections);
		if (!programs.isEmpty()) unchecked.add("실행이 막힌 외부 프로그램: " + programs);
		unchecked.add("접속자 없이 확인했습니다. 명령어, GUI, 전투 같은 플레이어 행동은 확인하지 않았습니다.");

		if (measured < 60) unchecked.add("짧게 측정해서 렉과 늦게 나오는 에러는 놓칠 수 있습니다.");

		if (before.failure() != null)
			return new Verdict(Level.UNKNOWN, List.of("기존 버전이 " + before.failure() + ". 비교할 기준이 없습니다."), unchecked);

		var danger = new ArrayList<String>();
		var caution = new ArrayList<String>();
		if (after.failure() != null) danger.add("새 버전 서버가 " + after.failure());

		Run.Metrics old = before.metrics();
		Run.Metrics now = after.metrics();
		if (now != null) {
			old.plugins().forEach((name, enabled) -> {
				if (enabled && !name.equals(candidate.name()) && !now.plugins().getOrDefault(name, false)) danger.add("꺼진 플러그인: " + name);
			});
			boolean wasOff = replaced != null && !old.plugins().getOrDefault(candidate.name(), false);
			if (!now.plugins().getOrDefault(candidate.name(), false))
				danger.add("새 버전이 켜지지 않음: " + candidate.name() + (wasOff ? " (기존 버전도 꺼져 있었음)" : ""));

			if (old.mspt() < 50 && now.mspt() >= 50) danger.add(change("평균 MSPT", old.mspt(), now.mspt(), "ms"));
			else if (grew(old.mspt(), now.mspt(), 0.2, 2)) caution.add(change("평균 MSPT", old.mspt(), now.mspt(), "ms"));
			if (grew(old.heapMb(), now.heapMb(), 0.2, 200)) caution.add(change("메모리", old.heapMb(), now.heapMb(), "MB"));
			if (old.blockedThreads() == 0 && now.blockedThreads() > 0) caution.add("막힌 스레드: " + now.blockedThreads() + "개");
			if (grew(before.startupMillis() / 1000.0, after.startupMillis() / 1000.0, 0.3, 10))
				caution.add(change("시작 시간", before.startupMillis() / 1000.0, after.startupMillis() / 1000.0, "초"));
		}

		Set<String> known = before.problems().stream().map(ConsoleLog.Problem::key).collect(Collectors.toSet());
		for (ConsoleLog.Problem problem : after.problems())
			if (!known.contains(problem.key())) {
				if (problem.from(candidate)) danger.add("새 에러: " + problem.title());
				else caution.add("다른 곳의 새 에러: " + problem.title());
			}

		if (after.failure() == null) {
			var changed = new ArrayList<String>();
			after.schema().stream().filter(column -> !before.schema().contains(column)).forEach(column -> changed.add("+ " + column));
			before.schema().stream().filter(column -> !after.schema().contains(column)).forEach(column -> changed.add("- " + column));
			if (!changed.isEmpty()) caution.add(SCHEMA + " (배포 후 자동으로 되돌릴 수 없음): " + String.join(", ", changed));
		}

		Set<String> tried = before.blocked().stream().map(Verdict::connection).collect(Collectors.toSet());
		// Other plugins connect at times of their own choosing, and bStats reports after a random delay: neither is this version's doing.
		after.blocked().stream().filter(line -> line.contains("\t" + candidate.file().getFileName() + " ") && !line.endsWith("MetricsBase"))
				.map(Verdict::connection).distinct().filter(line -> !tried.contains(line))
				.forEach(line -> caution.add("새로 생긴 연결 시도 (막힘): " + line));

		var reasons = new ArrayList<>(danger);
		reasons.addAll(caution);
		return new Verdict(!danger.isEmpty() ? Level.DANGER : !caution.isEmpty() ? Level.CAUTION : Level.PASS, reasons, unchecked);
	}

	/** The programs that were stopped, or the jars whose connections were. The guard's log has the details. */
	private static String names(Run run, boolean programs) {
		return run.blocked().stream().map(line -> line.split("\t")).filter(parts -> parts[0].equals("PROCESS") == programs)
				.map(parts -> programs ? parts[1].substring(Math.max(parts[1].lastIndexOf('/'), parts[1].lastIndexOf('\\')) + 1)
						: parts[2].contains(" ") ? parts[2].substring(0, parts[2].lastIndexOf(' ')) : "알 수 없음")
				.distinct().sorted().collect(Collectors.joining(", "));
	}

	private static boolean grew(double before, double after, double share, double least) {
		return after - before >= least && after >= before * (1 + share);
	}

	private static String change(String name, double before, double after, String unit) {
		return "%s: %.1f%s → %.1f%s".formatted(name, before, unit, after, unit);
	}

	/** Leaves out the address, as one service may answer from many, and the jar's name, which changes with the version. */
	private static String connection(String line) {
		String[] parts = line.split("\t");
		String target = parts[0].equals("CONNECT") || parts[0].equals("UDP") ? "포트 " + parts[1].substring(parts[1].lastIndexOf(':') + 1) : parts[1];
		return parts[0] + " " + target + ", " + parts[2].substring(parts[2].lastIndexOf(' ') + 1);
	}
}
