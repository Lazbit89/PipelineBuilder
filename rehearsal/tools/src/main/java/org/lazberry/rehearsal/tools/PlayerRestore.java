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
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Saves every player each {@value #EVERY_MINUTES} minutes, when they leave, die, or the server stops, and puts a saved state back.
 * Admins choose it in {@link RestoreGui}; the order is a file in {@code pending} until the player is online, loaded and alive.
 * Saves are {@code players/<uuid>/<time>-<cause>.json.gz}.
 */
final class PlayerRestore implements Listener {
	private static final int EVERY_MINUTES = 10;
	static final int KEEP_DAYS = 14;

	private final Tools plugin;
	private final Path players, pending;
	/** One thread, so a player's saves are written in order. */
	private final ExecutorService disk = Executors.newSingleThreadExecutor();
	private final BukkitTask timer;
	private final RestoreCommand command = new RestoreCommand(this);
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
		command.add();
	}

	/** @param closing the server stops: its players leave without a quit event reaching us */
	void stop(boolean closing) {
		timer.cancel();
		command.remove();
		// Without the listener its items could be taken out.
		for (Player p : Bukkit.getOnlinePlayers()) if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof RestoreGui) p.closeInventory();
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

	@EventHandler
	void onClick(InventoryClickEvent event) {
		var top = event.getView().getTopInventory();
		if (!(top.getHolder(false) instanceof RestoreGui gui)) return;
		event.setCancelled(true);
		if (event.getClickedInventory() == top) gui.click(event.getSlot());
	}

	@EventHandler
	void onDrag(InventoryDragEvent event) {
		if (event.getView().getTopInventory().getHolder(false) instanceof RestoreGui) event.setCancelled(true);
	}

	static long time(String save) { return Long.parseLong(save.substring(0, save.indexOf('-'))); }

	static String cause(String save) { return save.substring(save.indexOf('-') + 1, save.indexOf('.')); }

	/** Opens the saves of that player up to that time. */
	void show(Player viewer, String name, long until) {
		disk.execute(() -> {
			try {
				Path folder = folderOf(name);
				var saves = folder == null ? new ArrayList<String>() : saves(folder);
				saves.removeIf(save -> time(save) > until);
				String shown = folder == null ? name : Files.readString(folder.resolve("name"));
				Bukkit.getScheduler().runTask(plugin, () -> {
					if (timer.isCancelled() || !viewer.isOnline()) return;
					if (saves.isEmpty()) viewer.sendMessage("§c" + shown + "님의 " + (folder == null ? "저장된 기록이 없습니다." : "그 시각이나 그 전에 저장된 기록이 없습니다."));
					else viewer.openInventory(new RestoreGui(this, viewer, UUID.fromString(folder.getFileName().toString()), shown, saves).getInventory());
				});
			} catch (IOException | RuntimeException e) {
				cannotRead(viewer, name, e);
			}
		});
	}

	/** Reads a save for that window. */
	void load(RestoreGui gui, UUID uuid, String file, Player viewer) {
		disk.execute(() -> {
			try {
				var save = Save.read(players.resolve(uuid.toString()).resolve(file));
				ItemStack[] inventory = Save.unpack(save.inventory()), ender = Save.unpack(save.ender());
				Bukkit.getScheduler().runTask(plugin, () -> gui.open(file, save, inventory, ender));
			} catch (IOException | RuntimeException e) {
				cannotRead(viewer, file, e);
			}
		});
	}

	private void cannotRead(Player viewer, String what, Exception e) {
		if (!plugin.isEnabled()) return;
		plugin.getLogger().log(Level.SEVERE, "Could not read the saves: " + what, e);
		viewer.sendMessage("§c기록을 읽지 못했습니다. 서버 로그를 확인해 주세요.");
	}

	/** @return null when nothing is saved; a name that two accounts have had belongs to the one seen last */
	private Path folderOf(String name) throws IOException {
		Path found = null;
		long last = -1;
		try (var folders = Files.newDirectoryStream(players)) {
			for (Path folder : folders) {
				Path file = folder.resolve("name");
				if (!Files.exists(file) || !Files.readString(file).equalsIgnoreCase(name)) continue;
				var saves = saves(folder);
				if (saves.isEmpty() || time(saves.getFirst()) <= last) continue;
				last = time(saves.getFirst());
				found = folder;
			}
		}
		return found;
	}

	/** Newest first. */
	private static ArrayList<String> saves(Path folder) throws IOException {
		var saves = new ArrayList<String>();
		try (var files = Files.newDirectoryStream(folder, "*.json.gz")) {
			for (Path file : files) saves.add(file.getFileName().toString());
		}
		saves.sort(Comparator.comparingLong(PlayerRestore::time).reversed());
		return saves;
	}

	/** Main thread. What waits for this player, or failed, or null. */
	JsonObject order(UUID uuid) {
		try {
			return JsonParser.parseString(Files.readString(pending.resolve(uuid + ".json"))).getAsJsonObject();
		} catch (NoSuchFileException e) {
			return null;
		} catch (IOException | RuntimeException e) {
			plugin.getLogger().log(Level.WARNING, "Could not read the restore of " + uuid, e);
			return null;
		}
	}

	/** Main thread. Replaces what waits for this player. @param save null to cancel */
	void order(Player admin, UUID uuid, String name, String save, String part) {
		admin.closeInventory();
		if (!admin.hasPermission(RestoreCommand.PERMISSION)) return;
		Path order = pending.resolve(uuid + ".json");
		try {
			if (save == null) {
				Files.deleteIfExists(order);
				plugin.getLogger().info(admin.getName() + " cancelled the restore of " + name);
				admin.sendMessage("§a" + name + "님의 복구 예약을 취소했습니다.");
				return;
			}
			var asked = new JsonObject();
			asked.addProperty("save", save);
			asked.addProperty("part", part);
			asked.addProperty("by", admin.getName());
			asked.addProperty("asked", System.currentTimeMillis()); // so the same choice made again is another order
			Path next = pending.resolve(uuid + ".part");
			Files.writeString(next, asked.toString());
			Files.move(next, order, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			plugin.getLogger().info(admin.getName() + " asked to restore " + name + " (" + part + ") from " + save);
			admin.sendMessage("§a" + name + "님의 복구를 요청했습니다. §7접속 중이면 바로, 아니면 다음 접속 때 적용됩니다.");
		} catch (IOException e) {
			plugin.getLogger().log(Level.SEVERE, "Could not order the restore of " + name, e);
			admin.sendMessage("§c복구를 요청하지 못했습니다. 서버 로그를 확인해 주세요.");
		}
	}

	private static void tell(JsonObject order, String message) {
		Player admin = order.has("by") ? Bukkit.getPlayerExact(order.get("by").getAsString()) : null;
		if (admin != null) admin.sendMessage(message);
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
			Bukkit.getScheduler().runTask(plugin, () -> restore(p, order, asked, wanted, save, inventory, ender));
		} catch (NoSuchFileException e) {
			if (text != null) fail(p, order, text, e); // else it was done or taken back just now
		} catch (IOException | RuntimeException e) {
			if (plugin.isEnabled() && text != null) fail(p, order, text, e);
		}
	}

	/** Main thread, in one tick, so nothing can be picked up or dropped between the save and the restore. */
	private void restore(Player p, Path order, String asked, JsonObject wanted, Save save, ItemStack[] inventory, ItemStack[] ender) {
		String name = wanted.get("save").getAsString(), part = wanted.get("part").getAsString();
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
			String when = When.show(time(name));
			plugin.getLogger().info("Restored " + p.getName() + " (" + part + ") from " + name);
			p.sendMessage("§a관리자가 회원님을 §f" + when + "§a 상태로 복구했습니다.");
			tell(wanted, "§a" + p.getName() + "님을 §f" + when + "§a 상태로 복구했습니다. §7직전 상태는 '복구하기 전' 기록에 있습니다.");
		} catch (IOException | ReflectiveOperationException | RuntimeException e) {
			fail(p, order, asked, e);
		}
	}

	/** Leaves the order with its problem for the window to show; it is not tried again. */
	private void fail(Player p, Path order, String asked, Exception e) {
		plugin.getLogger().log(Level.SEVERE, "Could not restore " + p.getName(), e);
		try {
			JsonObject failed = JsonParser.parseString(asked).getAsJsonObject();
			failed.addProperty("problem", e.getMessage() == null ? e.toString() : e.getMessage());
			Files.writeString(order, failed.toString());
			tell(failed, "§c" + p.getName() + "님을 복구하지 못했습니다: " + failed.get("problem").getAsString());
		} catch (IOException | RuntimeException again) {
			plugin.getLogger().log(Level.SEVERE, "Could not note the failure", again);
		}
	}

	/** Deletes what is too old, except what waits to be restored. */
	private void forget() {
		long before = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(KEEP_DAYS);
		try (var folders = Files.newDirectoryStream(players)) {
			for (Path folder : folders) {
				Path order = pending.resolve(folder.getFileName() + ".json");
				String waiting = Files.exists(order) ? Files.readString(order) : "";
				try (var saves = Files.newDirectoryStream(folder, "*.json.gz")) {
					for (Path save : saves) {
						String name = save.getFileName().toString();
						if (time(name) < before && !waiting.contains(name)) Files.delete(save);
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			plugin.getLogger().log(Level.WARNING, "Could not delete old player saves", e);
		}
	}
}
