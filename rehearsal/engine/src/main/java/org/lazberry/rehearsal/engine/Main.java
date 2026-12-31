package org.lazberry.rehearsal.engine;

import java.nio.file.Path;

public final class Main {
	private static final String USAGE = "Usage: rehearse --config rehearsal.json --plugin new-version.jar [--quick] [--allow-native] [--helper helper-folder --server server-id]";

	public static void main(String[] args) {
		System.exit(args.length > 0 && (args[0].equals("deploy") || args[0].equals("revert")) ? deploy(args) : run(args));
	}

	/** Started by the helper, which has checked the values. Results are in the deploy's own record. */
	private static int deploy(String[] args) {
		try {
			var values = new java.util.HashMap<String, String>();
			for (int i = 1; i + 1 < args.length; i += 2) values.put(args[i], args[i + 1]);
			var helper = new HelperLink(Path.of(values.get("--helper")), values.get("--server"));
			var config = Config.read(Path.of(values.get("--config")));
			var times = new Deploy.Times(Integer.parseInt(values.getOrDefault("--notice", "30")), Integer.parseInt(values.getOrDefault("--start", "300")), Integer.parseInt(values.getOrDefault("--watch", "120")), "ko".equals(values.get("--language")));
			var record = args[0].equals("deploy") ? Deploy.deploy(config, helper, values.get("--rehearsal"), times)
					: Deploy.revert(config, helper, values.get("--deploy"), times);
			System.out.println(record.outcome + (record.message == null ? "" : " " + record.message));
			return record.outcome == Deploy.Outcome.DONE ? 0 : 1;
		} catch (Stop e) {
			System.out.println("Stopped: " + e.getMessage());
		} catch (Exception e) {
			e.printStackTrace();
		}
		return 3;
	}

	/** 0 pass, 1 caution, 2 danger, 3 no verdict. */
	static int run(String[] args) {
		Path config = null, plugin = null, helper = null;
		String server = null;
		boolean allowNatives = false, quick = false;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--allow-native" -> allowNatives = true;
				case "--quick" -> quick = true;
				case "--config" -> config = i + 1 < args.length ? Path.of(args[++i]) : null;
				case "--plugin" -> plugin = i + 1 < args.length ? Path.of(args[++i]) : null;
				case "--helper" -> helper = i + 1 < args.length ? Path.of(args[++i]) : null;
				case "--server" -> server = i + 1 < args.length ? args[++i] : null;
				default -> {
					System.err.println("Unknown option: " + args[i] + "\n" + USAGE);
					return 3;
				}
			}
		}
		if (config == null || plugin == null) {
			System.err.println(USAGE);
			return 3;
		}
		try {
			var result = Rehearsal.run(quick ? Config.read(config).quick() : Config.read(config), plugin, allowNatives,
					helper == null || server == null ? null : new HelperLink(helper.toAbsolutePath(), server), step -> System.out.println("· " + step));
			Verdict verdict = result.verdict();
			System.out.println("\nVerdict: " + verdict.level().label);
			verdict.reasons().forEach(reason -> System.out.println("  - " + reason));
			System.out.println("Not checked");
			verdict.unchecked().forEach(line -> System.out.println("  - " + line));
			System.out.println("Details: " + result.folder());
			return verdict.level().ordinal();
		} catch (Stop e) {
			System.err.println("Stopped: " + e.getMessage());
		} catch (Exception e) {
			System.err.println("The rehearsal tool had a problem.");
			e.printStackTrace();
		}
		return 3;
	}

	private Main() {}
}
