package org.lazberry.rehearsal.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The editor on this computer: IntelliJ IDEA, or Visual Studio Code. */
final class Editor {
	private static Path program() {
		var places = new ArrayList<File>();
		for (String root : new String[]{System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA")}) {
			if (root == null) continue;
			for (String inside : List.of("JetBrains", "Programs")) {
				File[] all = new File(root, inside).listFiles((folder, name) -> name.startsWith("IntelliJ IDEA") || name.startsWith("IDEA"));
				if (all != null) places.addAll(List.of(all));
			}
		}
		places.sort(Comparator.comparing(File::getName).reversed()); // the newest year first
		for (File place : places) if (new File(place, "bin/idea64.exe").exists()) return place.toPath().resolve("bin/idea64.exe");
		for (String root : new String[]{System.getenv("LOCALAPPDATA") + "\\Programs", System.getenv("ProgramFiles")}) {
			Path code = Path.of(root, "Microsoft VS Code", "Code.exe");
			if (Files.exists(code)) return code;
		}
		return null;
	}

	/** @return null when none was found */
	static String name() {
		Path program = program();
		return program == null ? null : program.endsWith("Code.exe") ? "Visual Studio Code" : "IntelliJ IDEA";
	}

	/** @param file inside of the project, or null for the project alone */
	static void open(Path project, Path file, int line) throws IOException {
		Path program = program();
		if (program == null) throw new IOException("Neither IntelliJ IDEA nor Visual Studio Code was found on this computer.");
		var command = new ArrayList<>(List.of(program.toString(), project.toString()));
		if (file != null && program.endsWith("Code.exe")) command.addAll(List.of("--goto", file + ":" + line));
		else if (file != null) command.addAll(List.of("--line", String.valueOf(line), file.toString()));
		new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
	}

	private Editor() {}
}
