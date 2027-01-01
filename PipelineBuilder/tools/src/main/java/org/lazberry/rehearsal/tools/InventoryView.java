package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;

/**
 * /inventory &lt;player&gt;: what a player holds right now, and with {@value #EDIT} a way to change it.
 * The window is a picture. Each change is made in the player's own inventory and the admin's within one event, so an item is never in both.
 */
final class InventoryView implements Tools.Tool {
	private static final String EDIT = "servertools.inventory.edit";

	private final Tools plugin;
	private final BukkitTask timer;
	/** Null when this HuskSync is not supported: then the window is to look at only. */
	private final Synced synced;
	private final ToolCommand command = new ToolCommand("inventory", "인벤토리", "Shows and changes the inventory and ender chest of someone online.", "/inventory <player>", "servertools.inventory") {
		@Override
		void run(Player viewer, String[] args) {
			Player target = args.length == 1 ? Bukkit.getPlayerExact(args[0]) : null;
			if (args.length != 1) Words.tell(viewer, "§cUsage: /inventory <player>");
			else if (target == null) Words.tell(viewer, "§c" + args[0] + " is not online.");
			else viewer.openInventory(new View(viewer, target).getInventory());
		}
	};

	InventoryView(Tools plugin) {
		this.plugin = plugin;
		Synced known = null;
		try {
			known = new Synced(plugin);
		} catch (IllegalStateException e) {
			plugin.getLogger().log(Level.WARNING, "Inventories can be looked at but not changed", e);
		}
		synced = known;
		timer = Bukkit.getScheduler().runTaskTimer(plugin, () -> Window.open(View.class).forEach(View::show), 5, 5);
		command.add();
	}

	@Override
	public void stop(boolean closing) {
		timer.cancel();
		command.remove();
		Window.close(View.class);
		if (synced != null) synced.stop();
	}

	/** Rows 1-3 are the storage, row 4 the hotbar, row 6 helmet, chestplate, leggings, boots and the off hand. */
	private final class View extends Window {
		private static final int SWITCH = 52, ABOUT = 53;

		private final Player viewer, target;
		private boolean ender;

		View(Player viewer, Player target) {
			super(viewer, "Inventory of " + target.getName());
			this.viewer = viewer;
			this.target = target;
			show();
		}

		/** Who left and came back is another player object, and this one is no longer saved. */
		private boolean here() { return Bukkit.getPlayer(target.getUniqueId()) == target; }

		/** One's own inventory is on the screen already: changing it from both sides would mix them up. */
		private boolean canEdit() { return viewer != target && viewer.hasPermission(EDIT) && here() && !target.isDead() && synced != null && synced.has(target); }

		void show() {
			if (!here()) {
				window.getViewers().forEach(viewer -> Words.tell(viewer, "§e" + target.getName() + " has left."));
				close();
				return;
			}
			for (int slot = 0; slot < SWITCH; slot++) {
				ItemStack now = slot == 40 && !ender ? button(Material.GRAY_STAINED_GLASS_PANE, "§7Above: hotbar. Below: helmet, chestplate, leggings, boots, off hand") : held(slot);
				if (!Objects.equals(window.getItem(slot), now)) window.setItem(slot, now);
			}
			window.setItem(SWITCH, ender ? button(Material.CHEST, "§fShow inventory") : button(Material.ENDER_CHEST, "§fShow ender chest"));
			window.setItem(ABOUT, button(Material.PLAYER_HEAD, "§e" + target.getName(), "§7Level: §f" + target.getLevel(),
					"§7Health: §f" + (int) Math.ceil(target.getHealth()), "§7Food: §f" + target.getFoodLevel(),
					canEdit() ? "§aYou can move items in and out." : "§8To look at only."));
		}

		private Inventory source() { return ender ? target.getEnderChest() : target.getInventory(); }

		/** The slot of {@link #source} that a window slot shows, or -1. */
		private int real(int slot) { return ender ? slot < source().getSize() ? slot : -1 : realSlot(slot); }

		private ItemStack held(int slot) { return real(slot) < 0 ? null : some(source().getItem(real(slot))); }

		/** The player may have moved it since the admin saw it. */
		private boolean asShown(int slot) { return real(slot) >= 0 && Objects.equals(some(window.getItem(slot)), held(slot)); }

		private void put(int slot, ItemStack item) {
			note(slot, held(slot), item);
			source().setItem(real(slot), item);
		}

		private void note(int slot, ItemStack before, ItemStack after) {
			plugin.getLogger().info(viewer.getName() + " changed the " + (ender ? "ender chest" : "inventory") + " of " + target.getName()
					+ (slot < 0 ? "" : ", slot " + real(slot)) + ": " + name(before) + " -> " + name(after));
		}

		@Override
		void click(int slot) {
			if (slot != SWITCH) return;
			ender = !ender;
			show();
		}

		@Override
		boolean allows(ClickType click) {
			return canEdit() && switch (click) {
				case LEFT, RIGHT, NUMBER_KEY, SWAP_OFFHAND, DROP, CONTROL_DROP, WINDOW_BORDER_LEFT, WINDOW_BORDER_RIGHT -> true;
				default -> false; // a double click would collect from the window too
			};
		}

		@Override
		void click(InventoryClickEvent event) {
			super.click(event);
			if (!canEdit()) return;
			if (event.getClickedInventory() == window) {
				if (asShown(event.getSlot())) change(event);
			} else if (event.isShiftClick()) give(event);
			show();
			viewer.updateInventory();
		}

		private void change(InventoryClickEvent event) {
			int slot = event.getSlot();
			ItemStack item = held(slot), cursor = some(event.getCursor());
			var own = viewer.getInventory();
			switch (event.getClick()) {
				case LEFT, RIGHT -> {
					boolean one = event.isRightClick();
					if (item == null && cursor == null) return;
					if (cursor == null) {
						int taken = one ? (item.getAmount() + 1) / 2 : item.getAmount();
						put(slot, of(item, item.getAmount() - taken));
						event.getView().setCursor(of(item, taken));
					} else if (item == null || item.isSimilar(cursor)) {
						int there = item == null ? 0 : item.getAmount(), added = Math.min(one ? 1 : cursor.getAmount(), cursor.getMaxStackSize() - there);
						if (added <= 0) return;
						put(slot, of(cursor, there + added));
						event.getView().setCursor(of(cursor, cursor.getAmount() - added));
					} else {
						put(slot, cursor);
						event.getView().setCursor(item);
					}
				}
				case SHIFT_LEFT, SHIFT_RIGHT -> {
					if (item != null) put(slot, left(own.addItem(item.clone())));
				}
				case NUMBER_KEY, SWAP_OFFHAND -> {
					int key = event.getClick() == ClickType.NUMBER_KEY ? event.getHotbarButton() : 40;
					ItemStack mine = some(own.getItem(key));
					if (item == null && mine == null) return;
					put(slot, mine);
					own.setItem(key, item);
				}
				default -> {}
			}
		}

		/** Shift click on one of the admin's own items. */
		private void give(InventoryClickEvent event) {
			ItemStack item = some(event.getCurrentItem());
			if (item == null) return;
			ItemStack left = left(source().addItem(item.clone()));
			event.getClickedInventory().setItem(event.getSlot(), left);
			note(-1, null, of(item, item.getAmount() - (left == null ? 0 : left.getAmount())));
		}

		@Override
		boolean allows(InventoryDragEvent event) {
			return canEdit() && event.getRawSlots().stream().allMatch(slot -> slot >= window.getSize() || asShown(slot));
		}

		@Override
		void dragged(InventoryDragEvent event) {
			event.getNewItems().forEach((slot, item) -> {
				if (slot < window.getSize()) put(slot, item.clone());
			});
		}
	}

	private static ItemStack some(ItemStack item) { return item == null || item.isEmpty() ? null : item; }

	private static ItemStack of(ItemStack item, int amount) { return amount <= 0 ? null : item.asQuantity(amount); }

	/** What did not fit. */
	private static ItemStack left(Map<Integer, ItemStack> rest) { return rest.isEmpty() ? null : rest.values().iterator().next(); }

	private static String name(ItemStack item) { return item == null ? "nothing" : item.getAmount() + " " + item.getType().getKey().getKey(); }

	/** The player's slot shown in a window slot, or -1. */
	static int realSlot(int slot) {
		if (slot < 27) return slot + 9; // storage
		if (slot < 36) return slot - 27; // hotbar
		if (slot >= 45 && slot < 49) return 84 - slot; // 39 helmet .. 36 boots
		return slot == 50 ? 40 : -1; // off hand
	}
}
