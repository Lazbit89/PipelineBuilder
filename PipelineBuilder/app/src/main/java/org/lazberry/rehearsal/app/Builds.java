package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The developer's projects and the last build of each. One build at a time, since each can take gigabytes of memory. */
final class Builds {
	/** @param running the folder of the build that is going on, or null; @param build the last one of the asked project, or null */
	record State(List<Projects.Project> projects, String running, Build.View build) {}

	private final Computers saved;
	private final Path scratch;
	private final Map<String, Build> last = new HashMap<>();
	private String newest;

	Builds(Computers saved, Path scratch) {
		this.saved = saved;
		this.scratch = scratch;
	}

	synchronized State state(String folder, String from) {
		var build = last.get(folder);
		return new State(saved.projects().stream().map(Path::of).map(Projects::read).toList(), busy() ? newest : null, build == null ? null : build.view(from.matches("\\d{1,9}") ? Integer.parseInt(from) : 0));
	}

	/** Takes a second or two. */
	List<Projects.Project> found() throws IOException {
		var known = saved.projects();
		return Projects.find(Path.of(System.getProperty("user.home"))).stream().filter(project -> !known.contains(project.folder())).toList();
	}

	/** @return the folder as it is in the list */
	String add(String typed) throws IOException {
		Path folder;
		try {
			folder = Path.of(typed.replace("\"", "").strip()).toAbsolutePath().normalize(); // Windows copies paths with quotes
		} catch (InvalidPathException e) {
			throw new IOException("There is no such folder: " + typed);
		}
		if (typed.isBlank() || !Files.isDirectory(folder)) throw new IOException("There is no such folder: " + typed);
		if (!Projects.isProject(folder)) throw new IOException("This is not a Gradle project: it has no settings.gradle or build.gradle file.");
		saved.project(folder.toString(), true);
		return folder.toString();
	}

	/** Nothing in the folder changes. */
	synchronized void remove(String folder) throws IOException {
		if (busy() && folder.equals(newest)) throw new IOException("Cancel the build first.");
		last.remove(folder);
		saved.project(folder, false);
	}

	synchronized void start(String folder) throws IOException {
		// Building runs the project's own code, so only what the user has added.
		if (!saved.projects().contains(folder)) throw new IOException("There is no such record.");
		if (busy()) throw new IOException("Another build is running. Try again when it is done.");
		last.put(folder, new Build(Path.of(folder), scratch));
		newest = folder;
	}

	/** Shows a project in the editor, at one of its files if that is given, or in the file manager. */
	void open(String folder, String file, String line, boolean explorer) throws IOException {
		if (!saved.projects().contains(folder)) throw new IOException("There is no such record.");
		Path root = Path.of(folder), at = file.isEmpty() ? null : root.resolve(file).normalize();
		if (at != null && (!at.startsWith(root) || !Files.isRegularFile(at))) throw new IOException("There is no such file: " + file);
		if (explorer) java.awt.Desktop.getDesktop().open(root.toFile());
		else Editor.open(root, at, line.matches("\\d{1,7}") ? Integer.parseInt(line) : 1);
	}

	synchronized void cancel() {
		if (busy()) last.get(newest).cancel();
	}

	synchronized Path jar(String folder, String index) throws IOException {
		var build = last.get(folder);
		if (build == null || !index.matches("\\d{1,4}")) throw new IOException("There is no such record.");
		return build.jar(Integer.parseInt(index));
	}

	/** @return null when there is no project to look in */
	List<Sources.Place> places(List<Sources.Frame> frames) throws IOException {
		var projects = saved.projects();
		return projects.isEmpty() ? null : Sources.find(frames, projects);
	}

	private boolean busy() { return newest != null && last.containsKey(newest) && last.get(newest).running(); }
}
