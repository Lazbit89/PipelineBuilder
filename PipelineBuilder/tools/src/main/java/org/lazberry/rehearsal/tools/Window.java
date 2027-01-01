package org.lazberry.rehearsal.tools;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;

/** A chest window of buttons and shown items. The game itself never moves an item out of it or in. */
abstract class Window implements InventoryHolder {
	final Inventory window;

	/** Reads the texts, in the language of their game. */
	private final Player reader;

	Window(Player reader, String title) {
		this.reader = reader;
		window = Bukkit.createInventory(this, 54, Component.text(Words.in(reader, title)));
	}

	@Override
	public final Inventory getInventory() { return window; }

	abstract void click(int slot);

	/** A click anywhere while this window is open. It is cancelled already. */
	void click(InventoryClickEvent event) {
		if (event.getClickedInventory() == window) click(event.getSlot());
	}

	/** Whether the game may do this click, which is outside the window. */
	boolean allows(ClickType click) { return false; }

	/** Whether the game may spread the held item like this. */
	boolean allows(InventoryDragEvent event) { return false; }

	/** It is happening now. */
	void dragged(InventoryDragEvent event) {}

	/** Registered as long as the plugin runs, so that no window is ever open without it. */
	static final class Clicks implements Listener {
		@EventHandler
		void onClick(InventoryClickEvent event) {
			var top = event.getView().getTopInventory();
			if (!(top.getHolder(false) instanceof Window window)) return;
			if (event.getClickedInventory() != top && window.allows(event.getClick())) return;
			event.setCancelled(true);
			window.click(event);
		}

		@EventHandler
		void onDrag(InventoryDragEvent event) {
			if (event.getView().getTopInventory().getHolder(false) instanceof Window window && !window.allows(event)) event.setCancelled(true);
		}

		@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
		void onDragged(InventoryDragEvent event) {
			if (event.getView().getTopInventory().getHolder(false) instanceof Window window) window.dragged(event);
		}
	}

	static <T extends Window> List<T> open(Class<T> type) {
		return Bukkit.getOnlinePlayers().stream().map(p -> p.getOpenInventory().getTopInventory().getHolder(false)).filter(type::isInstance).map(type::cast).toList();
	}

	static void close(Class<? extends Window> type) { open(type).forEach(Window::close); }

	void close() { List.copyOf(window.getViewers()).forEach(viewer -> viewer.closeInventory()); }

	ItemStack button(Material icon, String name, String... lore) {
		var item = new ItemStack(icon);
		item.editMeta(meta -> {
			meta.displayName(text(Words.in(reader, name)));
			meta.lore(Arrays.stream(lore).filter(line -> !line.isEmpty()).map(line -> text(Words.in(reader, line))).toList());
			meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
		});
		return item;
	}

	private static Component text(String s) {
		return LegacyComponentSerializer.legacySection().deserialize(s).decoration(TextDecoration.ITALIC, false);
	}
}
