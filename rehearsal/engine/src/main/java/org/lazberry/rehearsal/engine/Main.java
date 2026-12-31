package org.lazberry.rehearsal.engine;

import java.nio.file.Path;

public final class Main {
	private static final String USAGE = "사용법: rehearse --config rehearsal.json --plugin 새버전.jar [--quick] [--allow-native]";

	public static void main(String[] args) {
		System.exit(run(args));
	}

	/** 0 pass, 1 caution, 2 danger, 3 no verdict. */
	static int run(String[] args) {
		Path config = null, plugin = null;
		boolean allowNatives = false, quick = false;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--allow-native" -> allowNatives = true;
				case "--quick" -> quick = true;
				case "--config" -> config = i + 1 < args.length ? Path.of(args[++i]) : null;
				case "--plugin" -> plugin = i + 1 < args.length ? Path.of(args[++i]) : null;
				default -> {
					System.err.println("알 수 없는 옵션: " + args[i] + "\n" + USAGE);
					return 3;
				}
			}
		}
		if (config == null || plugin == null) {
			System.err.println(USAGE);
			return 3;
		}
		try {
			var result = Rehearsal.run(quick ? Config.read(config).quick() : Config.read(config), plugin, allowNatives, step -> System.out.println("· " + step));
			Verdict verdict = result.verdict();
			System.out.println("\n판정: " + verdict.level().label);
			verdict.reasons().forEach(reason -> System.out.println("  - " + reason));
			System.out.println("확인 못 함");
			verdict.unchecked().forEach(line -> System.out.println("  - " + line));
			System.out.println("자세한 결과: " + result.folder());
			return verdict.level().ordinal();
		} catch (Stop e) {
			System.err.println("중단: " + e.getMessage());
		} catch (Exception e) {
			System.err.println("리허설 도구에 문제가 생겼습니다.");
			e.printStackTrace();
		}
		return 3;
	}

	private Main() {}
}
