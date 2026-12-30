package org.lazberry.rehearsal.engine;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A plugin that breaks in the way its jar's mode.txt says. */
public final class FixturePlugin extends JavaPlugin {
	@Override
	public void onEnable() {
		String mode;
		try (var in = getResource("mode.txt")) {
			mode = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		switch (mode) {
			case "throws" -> throw new IllegalStateException("broken on purpose");
			case "disables-itself" -> getServer().getPluginManager().disablePlugin(this);
			// What LazberryRegistryFramework does when it fails to boot.
			case "pretends" -> getSLF4JLogger().error("Framework failed to boot!", new IllegalStateException("on purpose"));
			case "slow" -> getServer().getScheduler().runTaskTimer(this, () -> {
				try {
					Thread.sleep(60);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}, 1, 1);
			default -> getLogger().info("fine");
		}
	}
}
