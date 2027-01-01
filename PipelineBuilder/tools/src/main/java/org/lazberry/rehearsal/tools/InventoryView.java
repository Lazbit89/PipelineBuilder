package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.Objects;

/** /inventory &lt;player&gt;: what a player holds right now, to look at only. */
final class InventoryView implements Tools.Tool {
	private final BukkitTask timer;
	private final ToolCommand command = new ToolCommand("inventory", "인벤토리", "Shows the inventory and ender chest of someone online.", "/inventory <player>", "servertools.inventory") {
		@Override
		void run(Player viewer, String[] args) {
			Player target = args.length == 1 ? Bukkit.getPlayerExact(args[0]) : null;
			if (args.length != 1) Words.tell(viewer, "§cUsage: /inventory <player>");
			else if (target == null) Words.tell(viewer, "§c" + args[0] + " is not online.");
			else viewer.openInventory(new View(viewer, target).getInventory());
		}
	};

	InventoryView(Tools plugin) {
		timer = Bukkit.getScheduler().runTaskTimer(plugin, () -> Window.open(View.class).forEach(View::show), 5, 5);
		command.add();
	}

	@Override
	public void stop(boolean closing) {
		timer.cancel();
		command.remove();
		Window.close(View.class);
	}

	/** Rows 1-3 are the storage, row 4 the hotbar, row 6 helmet, chestplate, leggings, boots and the off hand. */
	private static final class View extends Window {
		private static final int SWITCH = 52, ABOUT = 53;

		private final Player target;
		private boolean ender;

		View(Player viewer, Player target) {
			super(viewer, "Inventory of " + target.getName());
			this.target = target;
			show();
		}

		void show() {
			if (!target.isOnline()) {
				window.getViewers().forEach(viewer -> Words.tell(viewer, "§e" + target.getName() + " has left."));
				close();
				return;
			}
			for (int slot = 0; slot < SWITCH; slot++) {
				ItemStack now = item(slot);
				if (!Objects.equals(window.getItem(slot), now)) window.setItem(slot, now);
			}
			window.setItem(SWITCH, ender ? button(Material.CHEST, "§fShow inventory") : button(Material.ENDER_CHEST, "§fShow ender chest"));
			window.setItem(ABOUT, button(Material.PLAYER_HEAD, "§e" + target.getName(), "§7Level: §f" + target.getLevel(),
					"§7Health: §f" + (int) Math.ceil(target.getHealth()), "§7Food: §f" + target.getFoodLevel()));
		}

		private ItemStack item(int slot) {
			ItemStack item = null;
			if (ender) {
				if (slot < target.getEnderChest().getSize()) item = target.getEnderChest().getItem(slot);
			} else {
				int real = realSlot(slot);
				if (real >= 0) item = target.getInventory().getItem(real);
				else if (slot == 40) return button(Material.GRAY_STAINED_GLASS_PANE, "§7Above: hotbar. Below: helmet, chestplate, leggings, boots, off hand");
			}
			return item == null || item.isEmpty() ? null : item;
		}

		@Override
		void click(int slot) {
			if (slot != SWITCH) return;
			ender = !ender;
			show();
		}
	}

	/** The player's slot shown in a window slot, or -1. */
	static int realSlot(int slot) {
		if (slot < 27) return slot + 9; // storage
		if (slot < 36) return slot - 27; // hotbar
		if (slot >= 45 && slot < 49) return 84 - slot; // 39 helmet .. 36 boots
		return slot == 50 ? 40 : -1; // off hand
	}
}
