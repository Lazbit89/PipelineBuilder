package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Finds the lines of the user's own code that an error went through. */
final class Sources {
	/** One step of a stack trace. @param type the full name of the class */
	record Frame(String type, String file, int line) {}

	/** @param frame its place in what was asked; @param project the name of its project; @param folder where that is; @param path the file inside of it; @param code the lines around it, none when the file has become shorter; @param first the number of the first of them; @param changed when the file was last saved */
	record Place(int frame, String project, String folder, String path, int line, List<String> code, int first, long changed) {}

	/** @param first the number of the first line */
	record Code(List<String> lines, int first) {}

	private static final Set<String> SKIPPED = Set.of("build", "out", "target", "run", "node_modules");
	private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)");

	/** @return the lines around one, none when it cannot be read */
	static Code around(Path file, int line) {
		int first = Math.max(1, line - 6);
		List<String> code = List.of();
		try {
			if (line > 0 && Files.size(file) < 4_000_000) {
				// Some old sources are not UTF-8; a few odd letters are better than no code.
				var lines = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().toList();
				if (line <= lines.size()) code = List.copyOf(lines.subList(first - 1, Math.min(lines.size(), line + 6)));
			}
		} catch (IOException e) {
			// What goes with it has to do.
		}
		return new Code(code, first);
	}

	/** @param projects the first one that has a class wins; @return in the order of the frames, without those that are not in a project */
	static List<Place> find(List<Frame> frames, List<String> projects) throws IOException {
		var wanted = new HashSet<String>();
		for (Frame frame : frames) if (frame.file != null && frame.type != null) wanted.add(frame.file);
		var places = new HashMap<Integer, Place>();
		for (String project : projects) {
			if (places.size() == frames.size()) break;
			Path root = Path.of(project);
			var files = new HashMap<String, List<Path>>();
			if (Files.isDirectory(root)) Files.walkFileTree(root, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
					String name = String.valueOf(folder.getFileName());
					return !folder.equals(root) && (name.startsWith(".") || SKIPPED.contains(name)) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
					String name = file.getFileName().toString();
					if (wanted.contains(name)) files.computeIfAbsent(name, key -> new ArrayList<>()).add(file);
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }
			});
			Map<Path, String> packages = new HashMap<>();
			for (int i = 0; i < frames.size(); i++) {
				Frame frame = frames.get(i);
				if (places.containsKey(i) || !files.containsKey(frame.file)) continue;
				int dot = frame.type.lastIndexOf('.');
				String inside = dot < 0 ? "" : frame.type.substring(0, dot);
				for (Path file : files.get(frame.file)) {
					// Kotlin files may lie in any folder, so what the file says counts.
					if (!packages.computeIfAbsent(file, Sources::packageOf).equals(inside)) continue;
					Code code = around(file, frame.line);
					places.put(i, new Place(i, String.valueOf(root.getFileName()), project, root.relativize(file).toString(), frame.line, code.lines, code.first, file.toFile().lastModified()));
					break;
				}
			}
		}
		return places.values().stream().sorted(Comparator.comparingInt(Place::frame)).toList();
	}

	private static String packageOf(Path file) {
		try {
			var said = PACKAGE.matcher(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
			return said.find() ? said.group(1) : "";
		} catch (IOException e) {
			return "?";
		}
	}

	private Sources() {}
}
