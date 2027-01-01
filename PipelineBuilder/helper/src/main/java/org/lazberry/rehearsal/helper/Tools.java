package org.lazberry.rehearsal.helper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The plugin with the optional tools, in one server. Here they are switched; what they do with players happens in the game. */
final class Tools {
	static final Set<String> ALL = Set.of("playerRestore", "performance", "inventoryView", "moderation");
	/** They put their own copy of the inventory over a restored one. HuskSync is handled by the plugin. */
	private static final Pattern SYNC = Pattern.compile("(?i).*(PlayerDataBridge|InvSync|InventoryBridge|InventorySync|PlayerDataSync|PlayerSync).*\\.jar");

	private final Path plugins, data;

	Tools(String server) {
		plugins = Path.of(server, "plugins");
		data = plugins.resolve("ServerTools");
	}

	/** The names of the tools that are on. */
	Set<String> on() throws IOException {
		var config = config();
		return ALL.stream().filter(tool -> Helper.text(config, tool).equals("true")).collect(Collectors.toSet());
	}

	private JsonObject config() throws IOException {
		Path file = data.resolve("config.json");
		return Files.exists(file) ? JsonParser.parseString(Files.readString(file)).getAsJsonObject() : new JsonObject();
	}

	Path performance() { return data.resolve("performance"); }

	/** Whether that running server has loaded the plugin. */
	boolean loadedBy(long pid) throws IOException {
		Path file = data.resolve("running");
		return Files.exists(file) && Files.readString(file).equals(Long.toString(pid));
	}

	void turn(String tool, boolean on, Path jar) throws IOException {
		if (on) {
			if (!Files.exists(plugins.resolveSibling("server.properties"))) throw new IOException("This feature only works on Paper and Purpur servers.");
			Files.createDirectories(data);
			if (tool.equals("playerRestore")) try (var jars = Files.newDirectoryStream(plugins, "*.jar")) {
				for (Path other : jars)
					if (SYNC.matcher(other.getFileName().toString()).matches())
						throw new IOException("This cannot be used together with a plugin that syncs inventories: " + other.getFileName() + "\nOnly HuskSync is supported.");
			}
			install(jar);
		} else if (!Files.exists(data)) return;
		var config = config();
		config.addProperty(tool, on);
		Helper.write(data.resolve("config.json"), config.toString());
	}

	/** Brings the plugin of a server that uses it to this version. A running server keeps the file it has opened. */
	void update(Path jar) throws IOException {
		if (!on().isEmpty()) install(jar);
	}

	private void install(Path jar) throws IOException {
		Path installed = plugins.resolve("ServerTools.jar");
		if (Files.exists(installed) && Files.mismatch(jar, installed) == -1) return;
		Path next = plugins.resolve("ServerTools.jar.new");
		Files.copy(jar, next, StandardCopyOption.REPLACE_EXISTING);
		Files.move(next, installed, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}
}
