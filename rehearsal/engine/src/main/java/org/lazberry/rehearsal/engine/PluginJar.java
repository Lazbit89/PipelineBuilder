package org.lazberry.rehearsal.engine;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

/** A plugin as its own jar describes it. */
record PluginJar(Path file, String name, String version, boolean hasNatives) {

	/** Returns null when the jar is not a plugin. */
	static PluginJar read(Path file) throws IOException {
		try (var zip = new ZipFile(file.toFile())) {
			var entry = zip.getEntry("paper-plugin.yml");
			if (entry == null) entry = zip.getEntry("plugin.yml");
			if (entry == null) return null;
			Object yaml;
			try (var in = zip.getInputStream(entry)) {
				yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
			}
			if (!(yaml instanceof Map<?, ?> map) || map.get("name") == null) return null;
			boolean natives = zip.stream().anyMatch(e -> e.getName().matches(".*\\.(dll|so|dylib|jnilib)"));
			return new PluginJar(file, map.get("name").toString(), String.valueOf(map.get("version")), natives);
		} catch (org.yaml.snakeyaml.error.YAMLException | java.util.zip.ZipException e) {
			throw new Stop("Could not read the plugin information: " + file.getFileName());
		}
	}

	static List<PluginJar> in(Path folder) throws IOException {
		var plugins = new ArrayList<PluginJar>();
		if (!Files.isDirectory(folder)) return plugins;
		try (var files = Files.newDirectoryStream(folder, "*.jar")) {
			for (Path file : files) {
				PluginJar plugin = read(file);
				if (plugin != null) plugins.add(plugin);
			}
		}
		return plugins;
	}
}
