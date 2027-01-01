package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Whose data HuskSync has brought: until then a player holds nothing or something old. Everyone's without HuskSync. */
final class Synced implements Listener {
	private final Set<UUID> done;

	Synced(Tools plugin) {
		var manager = Bukkit.getPluginManager();
		var husk = manager.getPlugin("HuskSync");
		if (husk == null) {
			done = null;
			return;
		}
		done = ConcurrentHashMap.newKeySet();
		Bukkit.getOnlinePlayers().forEach(p -> done.add(p.getUniqueId())); // switched on while they play
		try {
			var loader = husk.getClass().getClassLoader();
			var complete = Class.forName("net.william278.husksync.event.BukkitSyncCompleteEvent", true, loader).asSubclass(Event.class);
			var user = complete.getMethod("getUser");
			var uuid = Class.forName("net.william278.husksync.user.User", true, loader).getMethod("getUuid");
			manager.registerEvent(complete, this, EventPriority.MONITOR, (listener, event) -> {
				try {
					done.add((UUID) uuid.invoke(user.invoke(event)));
				} catch (ReflectiveOperationException e) {
					throw new EventException(e);
				}
			}, plugin);
		} catch (ReflectiveOperationException | ClassCastException e) {
			throw new IllegalStateException("This HuskSync version is not supported", e);
		}
		manager.registerEvents(this, plugin);
	}

	boolean has(Player player) { return done == null || done.contains(player.getUniqueId()); }

	// Last: the restore tool still saves those who leave.
	@EventHandler(priority = EventPriority.MONITOR)
	void onQuit(PlayerQuitEvent event) { done.remove(event.getPlayer().getUniqueId()); }

	void stop() { HandlerList.unregisterAll(this); }
}
