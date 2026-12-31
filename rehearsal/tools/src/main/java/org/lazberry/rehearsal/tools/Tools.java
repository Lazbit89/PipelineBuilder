package org.lazberry.rehearsal.tools;

import com.google.gson.JsonParser;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;

/** Runs the tools that the app has switched on. A tool that is off has no listener and no task. */
public final class Tools extends JavaPlugin {
	private PlayerRestore restore;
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
		getServer().getScheduler().runTaskTimer(this, this::follow, 1, 20);
	}

	@Override
	public void onDisable() {
		if (restore != null) restore.stop(true);
		folder().resolve("running").toFile().delete();
	}

	Path folder() { return getDataFolder().toPath(); }

	/** Does what the app has written since the last look. */
	private void follow() {
		try {
			Path file = folder().resolve("config.json");
			String now = Files.exists(file) ? Files.readString(file) : "{}";
			if (!now.equals(config)) {
				config = now;
				var on = JsonParser.parseString(now).getAsJsonObject().get("playerRestore");
				boolean wanted = on != null && on.getAsBoolean();
				if (wanted && restore == null) restore = new PlayerRestore(this);
				else if (!wanted && restore != null) {
					restore.stop(false);
					restore = null;
				}
			}
			if (restore != null) restore.look();
		} catch (IOException | RuntimeException e) {
			getLogger().log(Level.SEVERE, "Could not follow the app's settings", e);
		}
	}
}
