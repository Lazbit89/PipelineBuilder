package org.lazberry.rehearsal.tools;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What single players are not allowed to do, kept in {@code limits.json}. It holds while the tool is on. */
final class Limits implements Listener {
	enum Limit {
		MOVE("Move"), INTERACT("Use, break and attack"), INVENTORY("Open inventories"), ITEMS("Drop and pick up items"), COMMANDS("Use commands");

		final String label;

		Limit(String label) { this.label = label; }
	}

	/** By name: newer servers have another name for the chorus fruit. */
	private static final Set<String> OWN_TELEPORTS = Set.of("ENDER_PEARL", "CHORUS_FRUIT", "CONSUMABLE_EFFECT");

	private final Path file;
	private final Map<UUID, Set<Limit>> limits;

	Limits(Tools plugin, Path file) throws IOException {
		this.file = file;
		limits = read(file);
		Bukkit.getPluginManager().registerEvents(this, plugin);
		for (Player player : Bukkit.getOnlinePlayers()) for (Limit limit : Limit.values()) if (has(player.getUniqueId(), limit)) begin(player, limit);
	}

	static Map<UUID, Set<Limit>> read(Path file) throws IOException {
		var limits = new HashMap<UUID, Set<Limit>>();
		if (Files.exists(file)) new Gson().fromJson(Files.readString(file), new TypeToken<Map<UUID, Set<Limit>>>() {}).forEach((player, set) -> {
			set.remove(null); // the name of a limit that this version does not have
			if (!set.isEmpty()) limits.put(player, EnumSet.copyOf(set));
		});
		return limits;
	}

	static void write(Path file, Map<UUID, Set<Limit>> limits) throws IOException {
		Path next = file.resolveSibling(file.getFileName() + ".part");
		Files.writeString(next, new Gson().toJson(limits));
		Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
	}

	void stop() { HandlerList.unregisterAll(this); }

	boolean has(UUID player, Limit limit) { return limits.getOrDefault(player, Set.of()).contains(limit); }

	/** Nothing changes when it cannot be written. */
	void set(UUID player, Limit limit, boolean on) throws IOException {
		var next = new HashMap<>(limits);
		var set = EnumSet.noneOf(Limit.class);
		set.addAll(limits.getOrDefault(player, Set.of()));
		if (on) set.add(limit);
		else set.remove(limit);
		if (set.isEmpty()) next.remove(player);
		else next.put(player, set);
		write(file, next);
		limits.clear();
		limits.putAll(next);
		Player online = Bukkit.getPlayer(player);
		if (on && online != null) begin(online, limit);
	}

	/** Ends what they are in the middle of. */
	private static void begin(Player player, Limit limit) {
		if (limit == Limit.MOVE) player.leaveVehicle(); // whoever steers one moves without a move event of their own
		if (limit == Limit.INVENTORY) player.closeInventory();
	}

	private boolean stops(Entity who, Limit limit) {
		if (!(who instanceof Player player) || !has(player.getUniqueId(), limit)) return false;
		player.sendActionBar(Component.text(Words.in(player, "An admin has blocked this: " + limit.label)));
		return true;
	}

	private void check(Entity who, Limit limit, Cancellable event) {
		if (stops(who, limit)) event.setCancelled(true);
	}

	@EventHandler
	void onJoin(PlayerJoinEvent event) {
		if (has(event.getPlayer().getUniqueId(), Limit.MOVE)) begin(event.getPlayer(), Limit.MOVE);
	}

	/** Looking around and falling stay possible: who hangs in the air is kicked for flying. */
	@EventHandler(priority = EventPriority.LOWEST)
	void onMove(PlayerMoveEvent event) {
		var from = event.getFrom();
		var to = event.getTo();
		if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY() || !stops(event.getPlayer(), Limit.MOVE)) return;
		var back = from.clone();
		back.setY(Math.min(from.getY(), to.getY()));
		back.setRotation(to.getYaw(), to.getPitch());
		event.setTo(back);
	}

	@EventHandler(priority = EventPriority.LOWEST)
	void onTeleport(PlayerTeleportEvent event) {
		if (OWN_TELEPORTS.contains(event.getCause().name())) check(event.getPlayer(), Limit.MOVE, event);
	}

	@EventHandler(priority = EventPriority.LOWEST)
	void onMount(EntityMountEvent event) { check(event.getEntity(), Limit.MOVE, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onInteract(PlayerInteractEvent event) { check(event.getPlayer(), Limit.INTERACT, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onInteract(PlayerInteractEntityEvent event) { check(event.getPlayer(), Limit.INTERACT, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onInteract(PlayerInteractAtEntityEvent event) { check(event.getPlayer(), Limit.INTERACT, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onBreak(BlockBreakEvent event) { check(event.getPlayer(), Limit.INTERACT, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onAttack(PrePlayerAttackEntityEvent event) { check(event.getPlayer(), Limit.INTERACT, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onOpen(InventoryOpenEvent event) { check(event.getPlayer(), Limit.INVENTORY, event); }

	// Their own inventory opens without asking the server, but nothing in it moves.
	@EventHandler(priority = EventPriority.LOWEST)
	void onClick(InventoryClickEvent event) { check(event.getWhoClicked(), Limit.INVENTORY, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onDrag(InventoryDragEvent event) { check(event.getWhoClicked(), Limit.INVENTORY, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onSwap(PlayerSwapHandItemsEvent event) { check(event.getPlayer(), Limit.INVENTORY, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onDrop(PlayerDropItemEvent event) { check(event.getPlayer(), Limit.ITEMS, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onPickup(EntityPickupItemEvent event) { check(event.getEntity(), Limit.ITEMS, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onPickup(PlayerPickupArrowEvent event) { check(event.getPlayer(), Limit.ITEMS, event); }

	@EventHandler(priority = EventPriority.LOWEST)
	void onCommand(PlayerCommandPreprocessEvent event) { check(event.getPlayer(), Limit.COMMANDS, event); }
}
