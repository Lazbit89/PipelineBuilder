package org.lazberry.rehearsal.tools;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The saves of one player, newest first; a click shows what one holds, with the buttons that restore it.
 * {@link PlayerRestore} cancels every click and drag while it is open, and closes it before it stops doing so.
 */
final class RestoreGui implements InventoryHolder {
	private static final int PAGE = 45, BACK = 45, INVENTORY = 46, ENDER = 47, ABOUT = 49, ITEMS = 51, MONEY = 52, ALL = 53, NEXT = 53;
	private static final Map<String, String> CAUSE = Map.of("auto", "자동 저장", "quit", "나갈 때", "death", "죽기 직전", "stop", "서버 종료", "before", "복구하기 전");

	private final PlayerRestore tool;
	private final Player viewer;
	private final UUID uuid;
	private final String name;
	private final List<String> saves;
	private final Inventory window;
	private int offset;
	/** The save that is shown, with its items; all null in the list. */
	private String open;
	private Save save;
	private ItemStack[] inventory, ender;
	/** The restore button clicked once: the second click does it. */
	private int armed = -1;

	/** @param saves file names, newest first */
	RestoreGui(PlayerRestore tool, Player viewer, UUID uuid, String name, List<String> saves) {
		this.tool = tool;
		this.viewer = viewer;
		this.uuid = uuid;
		this.name = name;
		this.saves = saves;
		window = Bukkit.createInventory(this, 54, Component.text("플레이어 복구 - " + name));
		list();
	}

	@Override
	public Inventory getInventory() { return window; }

	private void list() {
		open = null;
		window.clear();
		JsonObject order = tool.order(uuid);
		for (int i = 0; i < PAGE && offset + i < saves.size(); i++) {
			String file = saves.get(offset + i);
			String title = "§e" + When.show(PlayerRestore.time(file)), cause = "§7" + CAUSE.getOrDefault(PlayerRestore.cause(file), "");
			if (order == null || !order.get("save").getAsString().equals(file)) window.setItem(i, button(Material.PAPER, title, cause, "§8클릭하면 내용을 봅니다."));
			else if (order.has("problem")) window.setItem(i, button(Material.BARRIER, title, cause, "§c복구하지 못했습니다: " + order.get("problem").getAsString()));
			else window.setItem(i, button(Material.CLOCK, title, cause, "§b다음 접속 때 복구될 예정"));
		}
		if (offset > 0) window.setItem(BACK, button(Material.ARROW, "§a이전 쪽"));
		if (offset + PAGE < saves.size()) window.setItem(NEXT, button(Material.ARROW, "§a다음 쪽"));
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
		window.setItem(BACK, button(Material.ARROW, "§a목록으로"));
		window.setItem(INVENTORY, button(Material.CHEST, "§f인벤토리 보기", "§7첫 줄은 단축바,", "§7마지막 줄은 신발, 바지, 갑옷, 투구, 왼손입니다."));
		window.setItem(ENDER, button(Material.ENDER_CHEST, "§f엔더 상자 보기"));
		window.setItem(ABOUT, button(Material.PLAYER_HEAD, "§e" + name + " §7(" + When.show(PlayerRestore.time(open)) + ")",
				"§7레벨: §f" + save.level(), "§7체력: §f" + (int) Math.ceil(save.health()), "§7배고픔: §f" + save.food(),
				"§7돈: §f" + (save.money() == null ? "기록 없음" : String.format("%,.0f", save.money()))));
		restoreButtons();
	}

	private void restoreButtons() {
		restoreButton(ITEMS, Material.IRON_CHESTPLATE, "아이템", "§7인벤토리, 엔더 상자, 경험치, 체력, 배고픔");
		if (save.money() == null) return;
		restoreButton(MONEY, Material.GOLD_INGOT, "돈", "§7돈만 되돌립니다.");
		restoreButton(ALL, Material.TOTEM_OF_UNDYING, "전부", "§7아이템과 돈 모두");
	}

	private void restoreButton(int slot, Material icon, String label, String what) {
		if (waits(slot)) window.setItem(slot, button(Material.CLOCK, "§b복구 예약 취소: " + label, "§8클릭하면 취소합니다."));
		else if (armed != slot) window.setItem(slot, button(icon, "§a복구: " + label, what, "§8두 번 클릭해야 실행됩니다."));
		else window.setItem(slot, button(Material.LIME_CONCRETE, "§e한 번 더 클릭하면 실행합니다: " + label, "§c" + name + "님의 지금 상태를 덮어씁니다.",
				"§7지금 상태도 기록에 남습니다.", slot == MONEY ? "" : "§7그 뒤에 상자에 넣거나 남에게 준 아이템은 두 개가 될 수 있습니다."));
	}

	private static String part(int slot) { return slot == ITEMS ? "ITEMS" : slot == MONEY ? "MONEY" : "ALL"; }

	private boolean waits(int slot) {
		JsonObject order = tool.order(uuid);
		return order != null && !order.has("problem") && order.get("save").getAsString().equals(open) && order.get("part").getAsString().equals(part(slot));
	}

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

	private static ItemStack button(Material icon, String name, String... lore) {
		var item = new ItemStack(icon);
		item.editMeta(meta -> {
			meta.displayName(text(name));
			meta.lore(Arrays.stream(lore).filter(line -> !line.isEmpty()).map(RestoreGui::text).toList());
			meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
		});
		return item;
	}

	private static Component text(String s) {
		return LegacyComponentSerializer.legacySection().deserialize(s).decoration(TextDecoration.ITALIC, false);
	}
}
