package org.lazberry.rehearsal.tools;

import com.google.gson.JsonObject;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The saves of one player, newest first; a click shows what one holds, with the buttons that restore it.
 */
final class RestoreGui extends Window {
	private static final int PAGE = 45, BACK = 45, INVENTORY = 46, ENDER = 47, ABOUT = 49, ITEMS = 51, MONEY = 52, ALL = 53, NEXT = 53;
	private static final Map<String, String> CAUSE = Map.of("auto", "Saved automatically", "quit", "Left the server", "death", "Before death", "stop", "Server stopped", "before", "Before a restore");

	private final PlayerRestore tool;
	private final Player viewer;
	private final UUID uuid;
	private final String name;
	private final List<String> saves;
	private int offset;
	/** The save that is shown, with its items; all null in the list. */
	private String open;
	private Save save;
	private ItemStack[] inventory, ender;
	/** The restore button clicked once: the second click does it. */
	private int armed = -1;

	/** @param saves file names, newest first */
	RestoreGui(PlayerRestore tool, Player viewer, UUID uuid, String name, List<String> saves) {
		super(viewer, "Restore player - " + name);
		this.tool = tool;
		this.viewer = viewer;
		this.uuid = uuid;
		this.name = name;
		this.saves = saves;
		list();
	}

	private void list() {
		open = null;
		window.clear();
		JsonObject order = tool.order(uuid);
		for (int i = 0; i < PAGE && offset + i < saves.size(); i++) {
			String file = saves.get(offset + i);
			String title = "§e" + When.show(PlayerRestore.time(file)), cause = "§7" + CAUSE.getOrDefault(PlayerRestore.cause(file), "");
			if (order == null || !order.get("save").getAsString().equals(file)) window.setItem(i, button(Material.PAPER, title, cause, "§8Click to see what it holds."));
			else if (order.has("problem")) window.setItem(i, button(Material.BARRIER, title, cause, "§cCould not restore: " + order.get("problem").getAsString()));
			else window.setItem(i, button(Material.CLOCK, title, cause, "§bRestored when they next join"));
		}
		if (offset > 0) window.setItem(BACK, button(Material.ARROW, "§aPrevious page"));
		if (offset + PAGE < saves.size()) window.setItem(NEXT, button(Material.ARROW, "§aNext page"));
	}

	/** Main thread, once the clicked save has been read. */
	void open(String file, Save save, ItemStack[] inventory, ItemStack[] ender) {
		open = file;
		this.save = save;
		this.inventory = inventory;
		this.ender = ender;
		contents(inventory);
	}

	private void contents(ItemStack[] items) {
		armed = -1;
		window.clear();
		for (int i = 0; i < Math.min(PAGE, items.length); i++) window.setItem(i, items[i]);
		window.setItem(BACK, button(Material.ARROW, "§aBack to the list"));
		window.setItem(INVENTORY, button(Material.CHEST, "§fShow inventory", "§7The first row is the hotbar,", "§7the last row holds boots, leggings, chestplate, helmet, off hand."));
		window.setItem(ENDER, button(Material.ENDER_CHEST, "§fShow ender chest"));
		window.setItem(ABOUT, button(Material.PLAYER_HEAD, "§e" + name + " §7(" + When.show(PlayerRestore.time(open)) + ")",
				"§7Level: §f" + save.level(), "§7Health: §f" + (int) Math.ceil(save.health()), "§7Food: §f" + save.food(),
				"§7Money: §f" + (save.money() == null ? "not recorded" : String.format("%,.0f", save.money()))));
		restoreButtons();
	}

	private void restoreButtons() {
		restoreButton(ITEMS, Material.IRON_CHESTPLATE, "Items", "§7Inventory, ender chest, experience, health, food");
		if (save.money() == null) return;
		restoreButton(MONEY, Material.GOLD_INGOT, "Money", "§7Restores only the money.");
		restoreButton(ALL, Material.TOTEM_OF_UNDYING, "Everything", "§7Items and money");
	}

	private void restoreButton(int slot, Material icon, String label, String what) {
		if (waits(slot)) window.setItem(slot, button(Material.CLOCK, "§bCancel the planned restore: " + label, "§8Click to cancel."));
		else if (armed != slot) window.setItem(slot, button(icon, "§aRestore: " + label, what, "§8Takes two clicks."));
		else window.setItem(slot, button(Material.LIME_CONCRETE, "§eClick again to do it: " + label, "§cReplaces what " + name + " has right now.",
				"§7The current state is saved too.", slot == MONEY ? "" : "§7Items put into chests or given away since then can end up twice."));
	}

	private static String part(int slot) { return slot == ITEMS ? "ITEMS" : slot == MONEY ? "MONEY" : "ALL"; }

	private boolean waits(int slot) {
		JsonObject order = tool.order(uuid);
		return order != null && !order.has("problem") && order.get("save").getAsString().equals(open) && order.get("part").getAsString().equals(part(slot));
	}

	@Override
	void click(int slot) {
		if (window.getItem(slot) == null) return;
		if (open == null) {
			if (slot < PAGE) tool.load(this, uuid, saves.get(offset + slot), viewer);
			else {
				offset += slot == NEXT ? PAGE : -PAGE;
				list();
			}
		} else switch (slot) {
			case BACK -> list();
			case INVENTORY -> contents(inventory);
			case ENDER -> contents(ender);
			case ITEMS, MONEY, ALL -> restore(slot);
			default -> { return; }
		}
		viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1f);
	}

	private void restore(int slot) {
		boolean cancel = waits(slot);
		if (!cancel && armed != slot) {
			armed = slot;
			restoreButtons();
			return;
		}
		tool.order(viewer, uuid, name, cancel ? null : open, part(slot));
	}
}
