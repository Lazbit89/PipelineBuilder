package org.lazberry.rehearsal.engine;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A plugin that breaks in the way its jar's mode.txt says. With "live-" in front it behaves during a rehearsal. */
public final class FixturePlugin extends JavaPlugin {
	@Override
	public void onEnable() {
		String mode;
		try (var in = getResource("mode.txt")) {
			mode = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		if (mode.startsWith("live-")) mode = System.getProperty("rehearsal.out") == null ? mode.substring(5) : "fine";
		getConfig().set("written-by", getPluginMeta().getVersion());
		saveConfig();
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
			case "exits" -> getServer().getScheduler().runTaskLater(this, () -> Runtime.getRuntime().halt(1), 100);
			case "errs-later" -> getServer().getScheduler().runTaskLater(this,
					() -> getSLF4JLogger().error("Could not pay out", new IllegalStateException("on purpose")), 100);
			case "hangs" -> {
				while (true) Thread.onSpinWait();
			}
			default -> getLogger().info("fine");
		}
	}
}
