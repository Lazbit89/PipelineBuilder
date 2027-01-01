package org.lazberry.rehearsal.tools;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import net.kyori.adventure.text.Component;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.ban.ProfileBanList;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * /manage &lt;player&gt; [reason]: kicks, bans, unbans and limits a player, online or not, and shows what was done to them before.
 * Bans are in the server's own list, so they hold without this tool, and /pardon lifts them too.
 */
final class Moderation implements Tools.Tool {
	private static final String PERMISSION = "servertools.moderate";

	private final Tools plugin;
	private final Path folder;
	private final Limits limits;
	private final ToolCommand command = new ToolCommand("manage", "관리", "Kicks and bans players and shows their history.", "/manage <player> [reason]", PERMISSION) {
		@Override
		void run(Player staff, String[] args) {
			if (args.length == 0) {
				Words.tell(staff, "§cUsage: /manage <player> [reason]");
				return;
			}
			PlayerProfile profile = find(args[0]);
			if (profile == null) Words.tell(staff, "§c" + args[0] + " has never been on this server.");
			else staff.openInventory(new View(staff, profile, String.join(" ", Arrays.copyOfRange(args, 1, args.length))).getInventory());
		}
	};

	Moderation(Tools plugin) throws IOException {
		this.plugin = plugin;
		folder = Files.createDirectories(plugin.folder().resolve("moderation"));
		limits = new Limits(plugin, folder.resolve("limits.json"));
		command.add();
	}

	@Override
	public void stop(boolean closing) {
		command.remove();
		Window.close(View.class);
		limits.stop();
	}

	private static ProfileBanList bans() { return Bukkit.getBanList(BanList.Type.PROFILE); }

	private static PlayerProfile find(String name) {
		Player online = Bukkit.getPlayerExact(name);
		if (online != null) return online.getPlayerProfile();
		var known = Bukkit.getOfflinePlayerIfCached(name);
		if (known != null) return Bukkit.createProfile(known.getUniqueId(), known.getName());
		// Banned long ago: the server has forgotten the name, its ban list has not.
		for (BanEntry<? super PlayerProfile> entry : bans().<BanEntry<? super PlayerProfile>>getEntries())
			if (entry.getBanTarget() instanceof PlayerProfile banned && name.equalsIgnoreCase(banned.getName()) && banned.getId() != null) return banned;
		return null;
	}

	private void note(UUID player, String what, Player staff, String reason, Date until) {
		var line = new JsonObject();
		line.addProperty("t", System.currentTimeMillis());
		line.addProperty("what", what);
		line.addProperty("by", staff.getName());
		line.addProperty("reason", reason);
		if (until != null) line.addProperty("until", until.getTime());
		try {
			Files.writeString(folder.resolve(player + ".jsonl"), line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			plugin.getLogger().log(Level.SEVERE, "Could not note: " + line, e);
			Words.tell(staff, "§cCould not write the record. Check the server log.");
		}
	}

	/** Newest first. */
	private List<JsonObject> history(UUID player) {
		var history = new ArrayList<JsonObject>();
		Path file = folder.resolve(player + ".jsonl");
		try {
			if (Files.exists(file)) for (String line : Files.readAllLines(file)) {
				try {
					history.addFirst(JsonParser.parseString(line).getAsJsonObject());
				} catch (JsonSyntaxException | IllegalStateException e) {
					// Cut off by a crash.
				}
			}
		} catch (IOException e) {
			plugin.getLogger().log(Level.SEVERE, "Could not read " + file, e);
		}
		return history;
	}

	private final class View extends Window {
		private static final int KICK = 0, FOREVER = 5, UNBAN = 7, ABOUT = 8, LIMITS = 9, HISTORY = 18;
		private static final Map<Integer, Integer> DAYS = Map.of(2, 1, 3, 7, 4, 30);
		private static final Map<String, String> WHAT = Map.of("kick", "§6Kick", "ban", "§cBan", "unban", "§aUnban");
		private static final Map<Limits.Limit, Material> ICONS = Map.of(Limits.Limit.MOVE, Material.LEATHER_BOOTS, Limits.Limit.INTERACT, Material.IRON_PICKAXE,
				Limits.Limit.INVENTORY, Material.CHEST, Limits.Limit.ITEMS, Material.HOPPER, Limits.Limit.COMMANDS, Material.COMMAND_BLOCK);

		private final Player staff;
		private final PlayerProfile target;
		private final String name, reason;
		/** The button clicked once: the second click does it. */
		private int armed = -1;

		View(Player staff, PlayerProfile target, String reason) {
			super(staff, "Manage player - " + target.getName());
			this.staff = staff;
			this.target = target;
			this.name = target.getName();
			this.reason = reason.isBlank() ? "No reason given" : reason;
			show();
		}

		private void show() {
			window.clear();
			BanEntry<?> ban = bans().getBanEntry(target);
			boolean online = Bukkit.getPlayer(target.getId()) != null;
			if (online) action(KICK, Material.IRON_DOOR, "Kick");
			DAYS.forEach((slot, days) -> action(slot, Material.IRON_BARS, "Ban for " + days + (days == 1 ? " day" : " days")));
			action(FOREVER, Material.BARRIER, "Ban forever");
			if (ban != null) action(UNBAN, Material.LIME_DYE, "Unban");
			window.setItem(ABOUT, button(Material.PLAYER_HEAD, "§e" + name, online ? "§aOnline" : "§7Offline",
					ban == null ? "§7Not banned" : "§cBanned: " + until(ban.getExpiration()), ban == null || ban.getReason() == null ? "" : "§7Reason of the ban: §f" + ban.getReason()));
			for (var limit : Limits.Limit.values()) {
				boolean blocked = limits.has(target.getId(), limit);
				window.setItem(LIMITS + limit.ordinal(), button(blocked ? Material.BARRIER : ICONS.get(limit), (blocked ? "§cBlocked: " : "§aAllowed: ") + limit.label,
						blocked ? "§8Click to allow it." : "§8Click to block it."));
			}
			var history = history(target.getId());
			for (int i = 0; HISTORY + i < window.getSize() && i < history.size(); i++) {
				var one = history.get(i);
				window.setItem(HISTORY + i, button(Material.PAPER, what(one.get("what").getAsString()) + " §7" + When.show(one.get("t").getAsLong()),
						"§7By: §f" + one.get("by").getAsString(), "§7Reason: §f" + one.get("reason").getAsString(),
						one.has("until") ? "§7Until: §f" + When.show(one.get("until").getAsLong()) : ""));
			}
			if (history.isEmpty()) window.setItem(HISTORY, button(Material.PAPER, "§7No records."));
		}

		private static String what(String what) {
			for (var limit : Limits.Limit.values()) {
				if (what.equals("block " + limit)) return "§cBlocked: " + limit.label;
				if (what.equals("allow " + limit)) return "§aAllowed: " + limit.label;
			}
			return WHAT.getOrDefault(what, "");
		}

		private void action(int slot, Material icon, String label) {
			if (armed == slot) window.setItem(slot, button(Material.LIME_CONCRETE, "§eClick again to do it: " + label, "§7Reason: §f" + reason));
			else window.setItem(slot, button(icon, "§f" + label, "§7Reason: §f" + reason, "§8Takes two clicks."));
		}

		@Override
		void click(int slot) {
			if (slot == ABOUT || slot >= LIMITS + Limits.Limit.values().length || window.getItem(slot) == null) return;
			staff.playSound(staff.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1f);
			if (slot >= LIMITS) {
				armed = -1;
				limit(Limits.Limit.values()[slot - LIMITS]);
			} else if (armed != slot) armed = slot;
			else {
				armed = -1;
				act(slot);
			}
			show();
		}

		/** Admins cannot be kicked, banned or limited here. */
		private boolean isAdmin() {
			Player online = Bukkit.getPlayer(target.getId());
			return online != null ? online.hasPermission(PERMISSION) : Bukkit.getOfflinePlayer(target.getId()).isOp();
		}

		private void limit(Limits.Limit limit) {
			if (!staff.hasPermission(PERMISSION)) return; // taken away while the window was open
			boolean block = !limits.has(target.getId(), limit);
			if (block && isAdmin()) {
				Words.tell(staff, "§cYou cannot limit another admin.");
				return;
			}
			try {
				limits.set(target.getId(), limit, block);
			} catch (IOException e) {
				plugin.getLogger().log(Level.SEVERE, "Could not save the limits", e);
				Words.tell(staff, "§cCould not save it. Check the server log.");
				return;
			}
			note(target.getId(), (block ? "block " : "allow ") + limit, staff, reason, null);
			plugin.getLogger().info(staff.getName() + (block ? " blocked for " : " allowed for ") + name + ": " + limit.label);
		}

		private void act(int slot) {
			UUID uuid = target.getId();
			Player online = Bukkit.getPlayer(uuid);
			if (!staff.hasPermission(PERMISSION)) return; // taken away while the window was open
			if (slot == UNBAN) {
				bans().pardon(target);
				note(uuid, "unban", staff, reason, null);
				Words.tell(staff, "§a" + name + " is no longer banned.");
				return;
			}
			if (isAdmin()) {
				Words.tell(staff, "§cYou cannot kick or ban another admin.");
				return;
			}
			if (slot == KICK) {
				if (online == null) {
					Words.tell(staff, "§e" + name + " has already left.");
					return;
				}
				online.kick(Component.text(Words.in(online, "You were kicked from the server.\nReason: " + reason)));
				note(uuid, "kick", staff, reason, null);
				Words.tell(staff, "§a" + name + " was kicked.");
				return;
			}
			Date until = slot == FOREVER ? null : Date.from(new Date().toInstant().plus(Duration.ofDays(DAYS.get(slot))));
			bans().addBan(target, reason, until, staff.getName());
			note(uuid, "ban", staff, reason, until);
			if (online != null) online.kick(Component.text(Words.in(online, "You are banned from the server. (" + until(until) + ")\nReason: " + reason)));
			Words.tell(staff, "§a" + name + " was banned. (" + until(until) + ")");
		}
	}

	private static String until(Date date) { return date == null ? "forever" : "until " + When.show(date.getTime()); }
}
