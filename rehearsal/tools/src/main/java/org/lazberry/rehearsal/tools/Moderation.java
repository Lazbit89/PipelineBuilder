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
 * /관리 &lt;닉네임&gt; [사유]: kicks, bans and unbans a player, online or not, and shows what was done to them before.
 * Bans are in the server's own list, so they hold without this tool, and /pardon lifts them too.
 */
final class Moderation implements Tools.Tool {
	private static final String PERMISSION = "servertools.moderate";

	private final Tools plugin;
	private final Path folder;
	private final ToolCommand command = new ToolCommand("관리", "플레이어를 추방하거나 밴하고, 그 기록을 봅니다.", "/관리 <닉네임> [사유]", PERMISSION) {
		@Override
		void run(Player staff, String[] args) {
			if (args.length == 0) {
				staff.sendMessage("§c사용법: /관리 <닉네임> [사유]");
				return;
			}
			PlayerProfile profile = find(args[0]);
			if (profile == null) staff.sendMessage("§c" + args[0] + "님은 이 서버에 접속한 적이 없습니다.");
			else staff.openInventory(new View(staff, profile, String.join(" ", Arrays.copyOfRange(args, 1, args.length))).getInventory());
		}
	};

	Moderation(Tools plugin) throws IOException {
		this.plugin = plugin;
		folder = Files.createDirectories(plugin.folder().resolve("moderation"));
		command.add();
	}

	@Override
	public void stop(boolean closing) {
		command.remove();
		Window.close(View.class);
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
			staff.sendMessage("§c기록을 남기지 못했습니다. 서버 로그를 확인해 주세요.");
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
		private static final int KICK = 0, FOREVER = 5, UNBAN = 7, ABOUT = 8, HISTORY = 18;
		private static final Map<Integer, Integer> DAYS = Map.of(2, 1, 3, 7, 4, 30);
		private static final Map<String, String> WHAT = Map.of("kick", "§6추방", "ban", "§c밴", "unban", "§a밴 해제");

		private final Player staff;
		private final PlayerProfile target;
		private final String name, reason;
		/** The button clicked once: the second click does it. */
		private int armed = -1;

		View(Player staff, PlayerProfile target, String reason) {
			super("접속자 관리 - " + target.getName());
			this.staff = staff;
			this.target = target;
			this.name = target.getName();
			this.reason = reason.isBlank() ? "사유 없음" : reason;
			show();
		}

		private void show() {
			window.clear();
			BanEntry<?> ban = bans().getBanEntry(target);
			boolean online = Bukkit.getPlayer(target.getId()) != null;
			if (online) action(KICK, Material.LEATHER_BOOTS, "추방");
			DAYS.forEach((slot, days) -> action(slot, Material.IRON_BARS, days + "일 밴"));
			action(FOREVER, Material.BARRIER, "영구 밴");
			if (ban != null) action(UNBAN, Material.LIME_DYE, "밴 해제");
			window.setItem(ABOUT, button(Material.PLAYER_HEAD, "§e" + name, online ? "§a접속 중" : "§7접속 중이 아님",
					ban == null ? "§7밴되지 않음" : "§c밴됨: " + until(ban.getExpiration()), ban == null || ban.getReason() == null ? "" : "§7밴 사유: §f" + ban.getReason()));
			var history = history(target.getId());
			for (int i = 0; HISTORY + i < window.getSize() && i < history.size(); i++) {
				var one = history.get(i);
				window.setItem(HISTORY + i, button(Material.PAPER, WHAT.getOrDefault(one.get("what").getAsString(), "") + " §7" + When.show(one.get("t").getAsLong()),
						"§7관리자: §f" + one.get("by").getAsString(), "§7사유: §f" + one.get("reason").getAsString(),
						one.has("until") ? "§7끝나는 때: §f" + When.show(one.get("until").getAsLong()) : ""));
			}
			if (history.isEmpty()) window.setItem(HISTORY, button(Material.PAPER, "§7기록이 없습니다."));
		}

		private void action(int slot, Material icon, String label) {
			if (armed == slot) window.setItem(slot, button(Material.LIME_CONCRETE, "§e한 번 더 클릭하면 실행합니다: " + label, "§7사유: §f" + reason));
			else window.setItem(slot, button(icon, "§f" + label, "§7사유: §f" + reason, "§8두 번 클릭해야 실행됩니다."));
		}

		@Override
		void click(int slot) {
			if (slot >= ABOUT || window.getItem(slot) == null) return;
			staff.playSound(staff.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1f);
			if (armed != slot) armed = slot;
			else {
				armed = -1;
				act(slot);
			}
			show();
		}

		private void act(int slot) {
			UUID uuid = target.getId();
			Player online = Bukkit.getPlayer(uuid);
			if (!staff.hasPermission(PERMISSION)) return; // taken away while the window was open
			if (slot == UNBAN) {
				bans().pardon(target);
				note(uuid, "unban", staff, reason, null);
				staff.sendMessage("§a" + name + "님의 밴을 해제했습니다.");
				return;
			}
			if (online != null ? online.hasPermission(PERMISSION) : Bukkit.getOfflinePlayer(uuid).isOp()) {
				staff.sendMessage("§c다른 관리자는 추방하거나 밴할 수 없습니다.");
				return;
			}
			if (slot == KICK) {
				if (online == null) {
					staff.sendMessage("§e" + name + "님은 이미 나갔습니다.");
					return;
				}
				online.kick(Component.text("서버에서 추방되었습니다.\n사유: " + reason));
				note(uuid, "kick", staff, reason, null);
				staff.sendMessage("§a" + name + "님을 추방했습니다.");
				return;
			}
			Date until = slot == FOREVER ? null : Date.from(new Date().toInstant().plus(Duration.ofDays(DAYS.get(slot))));
			bans().addBan(target, reason, until, staff.getName());
			note(uuid, "ban", staff, reason, until);
			if (online != null) online.kick(Component.text("서버에서 밴되었습니다. (" + until(until) + ")\n사유: " + reason));
			staff.sendMessage("§a" + name + "님을 밴했습니다. (" + until(until) + ")");
		}
	}

	private static String until(Date date) { return date == null ? "영구" : When.show(date.getTime()) + "까지"; }
}
