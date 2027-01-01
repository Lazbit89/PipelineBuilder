package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Changes to the files of one project that are shown first and written later. */
final class Sheet {
	/** @param before null when the file is new; @param after null when it goes */
	record Change(String path, String before, String after) {}

	/** @param mark + for new, - for gone, a space for as it was, … for lines left out */
	record Line(char mark, int number, String text) {}

	record File(String path, boolean fresh, List<Line> lines) {}

	private final Path folder;
	private final Map<String, Change> changes = new LinkedHashMap<>();

	/** @param folder null for a project that does not exist yet */
	Sheet(Path folder) { this.folder = folder; }

	/** @return the file as it will be, null when there is none */
	String read(String path) throws IOException {
		var change = changes.get(path);
		if (change != null) return change.after;
		if (folder == null || !Files.isRegularFile(folder.resolve(path))) return null;
		byte[] bytes = Files.readAllBytes(folder.resolve(path));
		String text = new String(bytes, StandardCharsets.UTF_8);
		// Writing it back would damage letters in another encoding.
		if (!MessageDigest.isEqual(text.getBytes(StandardCharsets.UTF_8), bytes)) throw new IOException(path + " is not written in UTF-8.");
		return text;
	}

	void write(String path, String text) throws IOException {
		String now = read(path);
		if (text.equals(now)) return;
		var change = changes.get(path);
		changes.put(path, new Change(path, change == null ? now : change.before, text));
	}

	List<Change> changes() { return List.copyOf(changes.values()); }

	/** Tells whether what is written is what was shown. */
	String hash() {
		try {
			var digest = MessageDigest.getInstance("SHA-256");
			for (var change : changes.values())
				for (String part : List.of(change.path, change.before == null ? "\0" : change.before, change.after)) {
					digest.update(part.getBytes(StandardCharsets.UTF_8));
					digest.update((byte) 0);
				}
			return HexFormat.of().formatHex(digest.digest());
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	List<File> shown() {
		return changes.values().stream().map(change -> new File(change.path, change.before == null, change.before == null ? whole(change.after) : difference(change.before, change.after))).toList();
	}

	private static List<Line> whole(String text) {
		var lines = new ArrayList<Line>();
		for (String line : text.lines().toList()) lines.add(new Line(' ', lines.size() + 1, line));
		return lines;
	}

	static List<Line> difference(String before, String after) {
		List<String> a = before.lines().toList(), b = after.lines().toList();
		int start = 0, endA = a.size(), endB = b.size();
		while (start < endA && start < endB && a.get(start).equals(b.get(start))) start++;
		while (endA > start && endB > start && a.get(endA - 1).equals(b.get(endB - 1))) {
			endA--;
			endB--;
		}
		int n = endA - start, m = endB - start;
		boolean plain = (long) n * m > 20_000_000; // then the whole middle counts as changed
		int[][] same = plain ? null : new int[n + 1][m + 1];
		if (!plain) for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
			same[i][j] = a.get(start + i).equals(b.get(start + j)) ? same[i + 1][j + 1] + 1 : Math.max(same[i + 1][j], same[i][j + 1]);
		var all = new ArrayList<Line>();
		for (int i = 0; i < start; i++) all.add(new Line(' ', i + 1, a.get(i)));
		for (int i = 0, j = 0; i < n || j < m; ) {
			if (!plain && i < n && j < m && a.get(start + i).equals(b.get(start + j))) {
				all.add(new Line(' ', start + j + 1, b.get(start + j)));
				i++;
				j++;
			} else if (i < n && (plain || j == m || same[i + 1][j] >= same[i][j + 1])) all.add(new Line('-', start + i + 1, a.get(start + i++)));
			else all.add(new Line('+', start + j + 1, b.get(start + j++)));
		}
		for (int j = endB; j < b.size(); j++) all.add(new Line(' ', j + 1, b.get(j)));

		var near = new ArrayList<Line>();
		for (int i = 0; i < all.size(); i++) {
			boolean close = false;
			for (int j = Math.max(0, i - 3); j <= Math.min(all.size() - 1, i + 3); j++) close |= all.get(j).mark != ' ';
			if (close) near.add(all.get(i));
			else if (near.isEmpty() || near.getLast().mark != '…') near.add(new Line('…', 0, ""));
		}
		return near;
	}

	/** Writes the changes to a folder. When one fails, those before it are taken back. */
	static void write(Path folder, List<Change> changes) throws IOException {
		var done = new ArrayList<Change>();
		try {
			for (var change : changes) {
				put(folder.resolve(change.path), change.after);
				done.add(change);
			}
		} catch (IOException e) {
			for (var change : done.reversed()) put(folder.resolve(change.path), change.before);
			throw e;
		}
	}

	private static void put(Path file, String text) throws IOException {
		if (text == null) {
			Files.deleteIfExists(file);
			return;
		}
		Files.createDirectories(file.getParent());
		Path part = file.resolveSibling(file.getFileName() + ".part");
		Files.writeString(part, text);
		Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
	}

	/** @return whether the files are still as these changes left them */
	static boolean stands(Path folder, List<Change> changes) throws IOException {
		var now = new Sheet(folder);
		for (var change : changes) if (!change.after.equals(now.read(change.path))) return false;
		return true;
	}
}
