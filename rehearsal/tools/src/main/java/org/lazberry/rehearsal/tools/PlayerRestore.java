package org.lazberry.rehearsal.tools;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Saves every player each {@value #EVERY_MINUTES} minutes, when they leave, die, or the server stops, and puts a saved state back.
 * The app asks for that with a file in {@code pending}; it waits there until the player is online, loaded and alive.
 * Saves are {@code players/<uuid>/<time>-<cause>.json.gz}, so the app can read them while the server is off.
 */
final class PlayerRestore implements Listener {
	private static final int EVERY_MINUTES = 10;
	private static final long KEEP = TimeUnit.DAYS.toMillis(14);
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("M월 d일 HH:mm").withZone(ZoneId.systemDefault());

	private final Tools plugin;
	private final Path players, pending;
	/** One thread, so a player's saves are written in order. */
	private final ExecutorService disk = Executors.newSingleThreadExecutor();
	private final BukkitTask timer;
	/** Whose data HuskSync has brought, or null without HuskSync: until then the player holds nothing or something old. */
	private final Set<UUID> synced;

	PlayerRestore(Tools plugin) throws IOException {
		this.plugin = plugin;
		players = Files.createDirectories(plugin.folder().resolve("players"));
		pending = Files.createDirectories(plugin.folder().resolve("pending"));
		var manager = Bukkit.getPluginManager();
		var husk = manager.getPlugin("HuskSync");
		if (husk == null) synced = null;
		else {
			synced = ConcurrentHashMap.newKeySet();
			Bukkit.getOnlinePlayers().forEach(p -> synced.add(p.getUniqueId())); // switched on while they play
			try {
				var loader = husk.getClass().getClassLoader();
				var done = Class.forName("net.william278.husksync.event.BukkitSyncCompleteEvent", true, loader).asSubclass(Event.class);
				var user = done.getMethod("getUser");
				var uuid = Class.forName("net.william278.husksync.user.User", true, loader).getMethod("getUuid");
				manager.registerEvent(done, this, EventPriority.MONITOR, (listener, event) -> {
					try {
						synced.add((UUID) uuid.invoke(user.invoke(event)));
					} catch (ReflectiveOperationException e) {
						throw new EventException(e);
					}
				}, plugin);
			} catch (ReflectiveOperationException | ClassCastException e) {
				throw new IllegalStateException("This HuskSync version is not supported", e);
			}
		}
		manager.registerEvents(this, plugin);
		long period = EVERY_MINUTES * 60 * 20L;
		timer = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
			for (Player p : Bukkit.getOnlinePlayers()) if (ready(p)) save(p, "auto");
			disk.execute(this::forget);
		}, period, period);
	}

	/** @param closing the server stops: its players leave without a quit event reaching us */
	void stop(boolean closing) {
		timer.cancel();
		HandlerList.unregisterAll(this);
		if (closing) for (Player p : Bukkit.getOnlinePlayers()) if (ready(p)) save(p, "stop");
		disk.shutdown();
		try {
			if (!disk.awaitTermination(30, TimeUnit.SECONDS)) plugin.getLogger().severe("Some player saves were not written in time.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	// Before other plugins clear or forget anything.
	@EventHandler(priority = EventPriority.LOWEST)
	void onQuit(PlayerQuitEvent event) {
		if (ready(event.getPlayer())) save(event.getPlayer(), "quit");
		if (synced != null) synced.remove(event.getPlayer().getUniqueId());
	}

	@EventHandler(priority = EventPriority.LOWEST)
	void onDeath(PlayerDeathEvent event) {
		if (synced == null || synced.contains(event.getEntity().getUniqueId())) save(event.getEntity(), "death");
	}

	/** A dead player's items lie on the ground, and what is given now would be dropped by the respawn. */
	private boolean ready(Player p) {
		return p.isOnline() && !p.isDead() && (synced == null || synced.contains(p.getUniqueId()));
	}

	private Path file(UUID uuid, String cause) { return players.resolve(uuid.toString()).resolve(System.currentTimeMillis() + "-" + cause + ".json.gz"); }

	private Double money(Player p) {
		try {
			return Money.of(p);
		} catch (ReflectiveOperationException | RuntimeException e) {
			plugin.getLogger().log(Level.WARNING, "Could not read the money of " + p.getName(), e);
			return null;
		}
	}

	private void save(Player p, String cause) {
		Path file = file(p.getUniqueId(), cause);
		var state = Save.of(p, money(p));
		disk.execute(() -> {
			try {
				write(state.get(), file);
			} catch (IOException | RuntimeException e) {
				plugin.getLogger().log(Level.SEVERE, "Could not save " + p.getName(), e);
			}
		});
	}

	private static void write(Save save, Path file) throws IOException {
		save.write(file);
		Files.writeString(file.resolveSibling("name"), save.name());
	}

	/** Once a second on the main thread: the restores that can be done now. */
	void look() throws IOException {
		try (var orders = Files.newDirectoryStream(pending, "*.json")) {
			for (Path order : orders) {
				Player p = Bukkit.getPlayer(UUID.fromString(order.getFileName().toString().replace(".json", "")));
				if (p != null && ready(p)) disk.execute(() -> prepare(p, order));
			}
		}
	}

	private void prepare(Player p, Path order) {
		String text = null;
		try {
			text = Files.readString(order);
			var wanted = JsonParser.parseString(text).getAsJsonObject();
			if (wanted.has("problem")) return;
			String name = wanted.get("save").getAsString();
			var save = Save.read(players.resolve(p.getUniqueId().toString()).resolve(name));
			ItemStack[] inventory = Save.unpack(save.inventory()), ender = Save.unpack(save.ender());
			String asked = text;
			Bukkit.getScheduler().runTask(plugin, () -> restore(p, order, asked, name, wanted.get("part").getAsString(), save, inventory, ender));
		} catch (NoSuchFileException e) {
			if (text != null) fail(p, order, text, e); // else it was done or taken back just now
		} catch (IOException | RuntimeException e) {
			if (plugin.isEnabled() && text != null) fail(p, order, text, e);
		}
	}

	/** Main thread, in one tick, so nothing can be picked up or dropped between the save and the restore. */
	private void restore(Player p, Path order, String asked, String name, String part, Save save, ItemStack[] inventory, ItemStack[] ender) {
		try {
			// Done already, taken back, or replaced by another choice.
			if (!ready(p) || !Files.exists(order) || !Files.readString(order).equals(asked)) return;
			p.closeInventory(); // the item on the cursor goes back first
			write(Save.of(p, money(p)).get(), file(p.getUniqueId(), "before"));
			// Gone before anything changes: a crash may lose the restore, but never does it twice.
			Files.delete(order);
			if (!part.equals("ITEMS") && save.money() != null) Money.set(p, save.money());
			if (!part.equals("MONEY")) save.apply(p, inventory, ender);
			p.saveData();
			String when = WHEN.format(Instant.ofEpochMilli(Long.parseLong(name.split("-")[0])));
			plugin.getLogger().info("Restored " + p.getName() + " (" + part + ") from " + name);
			p.sendMessage("§a관리자가 회원님을 §f" + when + "§a 상태로 복구했습니다.");
		} catch (IOException | ReflectiveOperationException | RuntimeException e) {
			fail(p, order, asked, e);
		}
	}

	/** Leaves the order with its problem for the app to show; it is not tried again. */
	private void fail(Player p, Path order, String asked, Exception e) {
		plugin.getLogger().log(Level.SEVERE, "Could not restore " + p.getName(), e);
		try {
			JsonObject failed = JsonParser.parseString(asked).getAsJsonObject();
			failed.addProperty("problem", e.getMessage() == null ? e.toString() : e.getMessage());
			Files.writeString(order, failed.toString());
		} catch (IOException | RuntimeException again) {
			plugin.getLogger().log(Level.SEVERE, "Could not note the failure", again);
		}
	}

	/** Deletes what is too old, except what waits to be restored. */
	private void forget() {
		long before = System.currentTimeMillis() - KEEP;
		try (var folders = Files.newDirectoryStream(players)) {
			for (Path folder : folders) {
				Path order = pending.resolve(folder.getFileName() + ".json");
				String waiting = Files.exists(order) ? Files.readString(order) : "";
				try (var saves = Files.newDirectoryStream(folder, "*.json.gz")) {
					for (Path save : saves) {
						String name = save.getFileName().toString();
						if (Long.parseLong(name.split("-")[0]) < before && !waiting.contains(name)) Files.delete(save);
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			plugin.getLogger().log(Level.WARNING, "Could not delete old player saves", e);
		}
	}
}
