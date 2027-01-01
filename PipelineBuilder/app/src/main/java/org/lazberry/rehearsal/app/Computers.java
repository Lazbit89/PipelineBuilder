package org.lazberry.rehearsal.app;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The computers the user has connected, which of them is in use, the language, whether the page moves, the warnings the user has muted, the projects to build, and whether an AI may use the app. Kept in one file. */
final class Computers {
	/** The file. @param motion null until the user has chosen, so the system decides; @param current the address of the one in use, or null; @param muted for each server, what the console no longer warns about */
	private record Saved(String language, Boolean motion, String current, List<Settings> computers, Map<String, Set<String>> muted, List<String> projects, boolean ai) {}

	static final List<String> LANGUAGES = List.of("en", "ko");

	private final Path file;
	private String language = "en", current;
	private Boolean motion;
	private List<Settings> all = List.of();
	private final Map<String, Set<String>> muted = new TreeMap<>();
	private List<String> projects = List.of();
	private boolean ai;

	Computers(Path file) throws IOException {
		this.file = file;
		if (!Files.exists(file)) return;
		try {
			var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
			var gson = new GsonBuilder().create();
			if (json.has("ssh")) { // written when there could be only one
				all = List.of(gson.fromJson(json, Settings.class));
				current = all.getFirst().ssh();
				return;
			}
			var saved = gson.fromJson(json, Saved.class);
			if (LANGUAGES.contains(saved.language)) language = saved.language;
			motion = saved.motion;
			if (saved.computers != null) all = List.copyOf(saved.computers);
			current = saved.current;
			ai = saved.ai;
			if (saved.projects != null) projects = List.copyOf(saved.projects);
			if (saved.muted != null) saved.muted.forEach((server, keys) -> muted.put(server, new LinkedHashSet<>(keys)));
		} catch (RuntimeException e) {
			throw new IOException("Could not read the settings file: " + file + "\n" + e.getMessage(), e);
		}
	}

	synchronized String language() { return language; }

	/** Null until the user has chosen. */
	synchronized Boolean motion() { return motion; }

	synchronized List<Settings> all() { return all; }

	/** Null when none is in use. */
	synchronized Settings current() { return find(current); }

	/** Null when it is not in the list. */
	synchronized Settings find(String ssh) { return all.stream().filter(one -> one.ssh().equals(ssh)).findFirst().orElse(null); }

	synchronized void speak(String code) throws IOException {
		if (!LANGUAGES.contains(code)) throw new IOException("There is no such request.");
		save(code, current, all);
	}

	synchronized void move(boolean on) throws IOException {
		motion = on;
		save(language, current, all);
	}

	/** Puts a computer in use, and in the list if it is new. */
	synchronized void use(Settings computer) throws IOException { save(language, computer.ssh(), with(computer)); }

	synchronized void rename(String ssh, String name) throws IOException {
		var old = find(ssh);
		if (old == null) throw new IOException("There is no such record.");
		save(language, current, with(new Settings(name, ssh, old.folder(), old.key())));
	}

	synchronized void remove(String ssh) throws IOException {
		save(language, ssh.equals(current) ? null : current, all.stream().filter(one -> !one.ssh().equals(ssh)).toList());
	}

	synchronized String muted() { return new Gson().toJson(muted); }

	/** @param key names the kind of message, as the page makes it */
	synchronized void mute(String server, String key, boolean on) throws IOException {
		if (!server.matches("[\\w-]{1,60}") || key.isBlank() || key.length() > 1000) throw new IOException("There is no such request.");
		var keys = muted.computeIfAbsent(server, none -> new LinkedHashSet<>());
		if (on ? !keys.add(key) : !keys.remove(key)) return;
		if (keys.isEmpty()) muted.remove(server);
		save(language, current, all);
	}

	/** Folders on this computer, the last added first. */
	synchronized List<String> projects() { return projects; }

	synchronized void project(String folder, boolean listed) throws IOException {
		var next = new ArrayList<>(projects);
		next.remove(folder);
		if (listed) next.addFirst(folder);
		projects = List.copyOf(next);
		save(language, current, all);
	}

	synchronized boolean ai() { return ai; }

	synchronized void ai(boolean on) throws IOException {
		ai = on;
		save(language, current, all);
	}

	private List<Settings> with(Settings computer) {
		var next = new ArrayList<>(all);
		next.replaceAll(one -> one.ssh().equals(computer.ssh()) ? computer : one);
		if (!next.contains(computer)) next.add(computer);
		return List.copyOf(next);
	}

	private void save(String language, String current, List<Settings> all) throws IOException {
		Files.createDirectories(file.toAbsolutePath().getParent());
		Path part = file.resolveSibling(file.getFileName() + ".part");
		Files.writeString(part, new GsonBuilder().setPrettyPrinting().create().toJson(new Saved(language, motion, current, all, muted, projects, ai)));
		Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
		this.language = language;
		this.current = current;
		this.all = all;
	}
}
