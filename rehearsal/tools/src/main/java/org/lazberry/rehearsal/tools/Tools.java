package org.lazberry.rehearsal.tools;

import com.google.gson.JsonParser;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;

/** Runs the tools that the app has switched on. A tool that is off has no listener, no command, no window and no task. */
public final class Tools extends JavaPlugin {
	/** Starts when it is made. */
	interface Tool {
		/** Once a second on the main thread. */
		default void look() throws IOException {}

		/** @param closing the server stops */
		void stop(boolean closing);
	}

	private interface Maker { Tool make(Tools plugin) throws IOException; }

	private static final Map<String, Maker> TOOLS = Map.of("playerRestore", PlayerRestore::new, "performance", Performance::new,
			"inventoryView", InventoryView::new, "moderation", Moderation::new);

	private final Map<String, Tool> running = new HashMap<>();
	private String config;

	@Override
	public void onEnable() {
		try {
			Files.createDirectories(folder());
			// How the app knows that this server has loaded the plugin.
			Files.writeString(folder().resolve("running"), Long.toString(ProcessHandle.current().pid()));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		getServer().getPluginManager().registerEvents(new Window.Clicks(), this);
		getServer().getScheduler().runTaskTimer(this, this::follow, 1, 20);
	}

	@Override
	public void onDisable() {
		running.forEach((name, tool) -> guard(name, () -> tool.stop(true)));
		folder().resolve("running").toFile().delete();
	}

	Path folder() { return getDataFolder().toPath(); }

	/** Does what the app has written since the last look. */
	private void follow() {
		guard("settings", () -> {
			Path file = folder().resolve("config.json");
			String now = Files.exists(file) ? Files.readString(file) : "{}";
			if (now.equals(config)) return;
			config = now;
			var wanted = JsonParser.parseString(now).getAsJsonObject();
			TOOLS.forEach((name, maker) -> guard(name, () -> {
				boolean on = wanted.has(name) && wanted.get(name).getAsBoolean();
				if (on && !running.containsKey(name)) running.put(name, maker.make(this));
				else if (!on && running.containsKey(name)) running.remove(name).stop(false);
			}));
			// Once and last: Paper reads the commands on another thread, and fails when they change meanwhile.
			getServer().getOnlinePlayers().forEach(Player::updateCommands);
		});
		running.forEach((name, tool) -> guard(name, tool::look));
	}

	private interface Work { void run() throws IOException; }

	/** One tool that fails leaves the others alone. */
	private void guard(String name, Work work) {
		try {
			work.run();
		} catch (IOException | RuntimeException e) {
			getLogger().log(Level.SEVERE, "Tool failed: " + name, e);
		}
	}
}
