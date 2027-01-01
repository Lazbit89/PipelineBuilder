package org.lazberry.rehearsal.app;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

/**
 * Whether a plugin can load on a server, from what the JARs say about themselves.
 * They name the plugins they need but not which version of them, so that part only a rehearsal shows.
 */
final class Needs {
	/** What the helper found. @param kind the file in the JAR that the text is from */
	record Described(String file, String kind, String text) {}

	/** @param minecraft empty and @param java 0 when unknown */
	record Server(String minecraft, int java, List<Described> plugins) {}

	/** @param met the required plugins that are there; @param optional the ones it can use but that are not there */
	record View(List<String> problems, List<String> met, List<String> optional) {}

	private record Plugin(String name, String version, String api, String main, Set<String> provides, Set<String> needs, Set<String> uses) {}

	static View check(Path jar, Server server) throws IOException {
		Plugin plugin = null;
		int java = 0;
		try (var zip = new ZipFile(jar.toFile())) {
			for (String kind : List.of("paper-plugin.yml", "plugin.yml")) {
				var entry = zip.getEntry(kind);
				if (entry == null) continue;
				try (var in = zip.getInputStream(entry)) {
					plugin = read(kind, new String(in.readNBytes(200_000), StandardCharsets.UTF_8));
				}
				break;
			}
			var main = plugin == null ? null : zip.getEntry(plugin.main.replace('.', '/') + ".class");
			if (main != null) try (var in = zip.getInputStream(main)) {
				byte[] head = in.readNBytes(8);
				if (head.length == 8) java = ((head[6] & 255) << 8 | head[7] & 255) - 44;
			}
		} catch (IOException e) {
			throw new IOException("This file is not a JAR, or it is damaged.");
		}
		if (plugin == null) return new View(List.of("This JAR is not a Paper plugin: it has no readable plugin.yml or paper-plugin.yml."), List.of(), List.of());
		return check(plugin, java, server);
	}

	private static View check(Plugin plugin, int java, Server server) {
		var problems = new LinkedHashSet<String>();
		var there = new HashMap<String, Plugin>();
		var others = new ArrayList<Plugin>();
		Plugin replaced = null;
		for (var one : server.plugins) {
			Plugin other = read(one.kind, one.text);
			if (other == null) continue;
			if (other.name.equals(plugin.name)) replaced = other;
			else others.add(other);
		}
		others.add(plugin);
		for (var other : others) {
			other.provides.forEach(name -> there.putIfAbsent(name, other));
			there.put(other.name, other);
		}

		// What it needs may itself lack something, and then neither loads.
		var open = new ArrayList<>(List.of(plugin));
		for (int i = 0; i < open.size(); i++)
			for (String name : open.get(i).needs) {
				Plugin other = there.get(name);
				if (other == null) problems.add(open.get(i).name + " needs " + name + ", but it is not on this server.");
				else if (!open.contains(other)) open.add(other);
			}
		if (replaced != null)
			for (var other : others)
				for (String name : other.needs)
					if (other != plugin && replaced.provides.contains(name) && !there.containsKey(name))
						problems.add(other.name + " needs " + name + ", which came with the current version of " + plugin.name + " but not with the new one.");
		if (newer(plugin.api, server.minecraft)) problems.add(plugin.name + " is made for Minecraft " + plugin.api + " or newer, but this server runs " + server.minecraft + ".");
		if (server.java > 0 && java > server.java) problems.add(plugin.name + " needs Java " + java + " or newer, but this server runs on Java " + server.java + ".");

		return new View(List.copyOf(problems), plugin.needs.stream().filter(there::containsKey).map(name -> (name + " " + there.get(name).version).strip()).toList(),
				plugin.uses.stream().filter(name -> !there.containsKey(name) && !plugin.needs.contains(name)).toList());
	}

	/** Numbers only: with anything else in them nothing is claimed. */
	static boolean newer(String wanted, String has) {
		if (!wanted.matches("\\d+(\\.\\d+)*") || !has.matches("\\d+(\\.\\d+)*")) return false;
		String[] a = wanted.split("\\."), b = has.split("\\.");
		for (int i = 0; i < Math.max(a.length, b.length); i++) {
			int compared = Integer.compare(i < a.length ? Integer.parseInt(a[i]) : 0, i < b.length ? Integer.parseInt(b[i]) : 0);
			if (compared != 0) return compared > 0;
		}
		return false;
	}

	/** @return null when it cannot be read */
	private static Plugin read(String kind, String text) {
		Object yaml;
		try {
			yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
		} catch (YAMLException e) {
			return null;
		}
		if (!(yaml instanceof Map<?, ?> map) || map.get("name") == null) return null;
		Set<String> needs = new LinkedHashSet<>(), uses = new LinkedHashSet<>();
		if (kind.equals("paper-plugin.yml")) {
			// Paper plugins list theirs apart for the server and for its start, and ignore depend and softdepend.
			if (map.get("dependencies") instanceof Map<?, ?> parts)
				for (Object part : parts.values())
					if (part instanceof Map<?, ?> entries)
						entries.forEach((name, how) -> (how instanceof Map<?, ?> set && Boolean.FALSE.equals(set.get("required")) ? uses : needs).add(name(name)));
		} else {
			needs.addAll(names(map.get("depend")));
			uses.addAll(names(map.get("softdepend")));
		}
		return new Plugin(name(map.get("name")), said(map, "version"), said(map, "api-version"), said(map, "main"), names(map.get("provides")), needs, uses);
	}

	private static String said(Map<?, ?> map, String key) { return map.get(key) == null ? "" : map.get(key).toString(); }

	private static Set<String> names(Object list) {
		var names = new LinkedHashSet<String>();
		if (list instanceof Collection<?> all) all.forEach(one -> names.add(name(one)));
		else if (list != null) names.add(name(list));
		return names;
	}

	/** Bukkit itself swaps the spaces. */
	private static String name(Object name) { return String.valueOf(name).replace(' ', '_'); }

	private Needs() {}
}
