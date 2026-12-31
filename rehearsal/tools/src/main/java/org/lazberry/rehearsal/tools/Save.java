package org.lazberry.rehearsal.tools;

import com.google.gson.Gson;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * One saved state of a player.
 * @param money null without an economy plugin
 * @param inventory the items as the game writes them, null for an empty slot; {@code shownInventory} is what the app shows of them
 */
record Save(String name, int level, float exp, double health, int food, float saturation, Double money,
            String[] inventory, String[] ender, List<Shown> shownInventory, List<Shown> shownEnder) {
	private static final Gson GSON = new Gson();

	/** @param type the item's key, like diamond_sword; @param name the one given to it, or null */
	record Shown(int slot, String type, int count, String name, List<String> lore, Map<String, Integer> enchants) {}

	/** Main thread. The slow part is in what it returns, which may run anywhere. */
	static Supplier<Save> of(Player p, Double money) {
		// getContents hands out live items: what happens to them later must not reach the save.
		ItemStack[] inventory = copy(p.getInventory().getContents()), ender = copy(p.getEnderChest().getContents());
		String name = p.getName();
		int level = p.getLevel(), food = p.getFoodLevel();
		float exp = p.getExp(), saturation = p.getSaturation();
		double health = p.getHealth() > 0 ? p.getHealth() : 20; // saved while dying
		return () -> new Save(name, level, exp, health, food, saturation, money, pack(inventory), pack(ender), show(inventory), show(ender));
	}

	/** Main thread. */
	@SuppressWarnings("deprecation") // the attribute's name differs between versions, this does not
	void apply(Player p, ItemStack[] inventory, ItemStack[] ender) {
		p.getInventory().setContents(inventory);
		p.getEnderChest().setContents(ender);
		p.setLevel(level);
		p.setExp(exp);
		p.setFoodLevel(food);
		p.setSaturation(saturation);
		p.setHealth(Math.min(health, p.getMaxHealth()));
	}

	static ItemStack[] unpack(String[] items) {
		return Arrays.stream(items).map(item -> item == null ? null : ItemStack.deserializeBytes(Base64.getDecoder().decode(item))).toArray(ItemStack[]::new);
	}

	/** Never leaves half a file behind. */
	void write(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		Path part = file.resolveSibling(file.getFileName() + ".part");
		try (var out = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(part)), StandardCharsets.UTF_8)) {
			GSON.toJson(this, out);
		}
		Files.move(part, file, StandardCopyOption.ATOMIC_MOVE);
	}

	static Save read(Path file) throws IOException {
		try (var in = new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8)) {
			return GSON.fromJson(in, Save.class);
		}
	}

	private static ItemStack[] copy(ItemStack[] items) {
		return Arrays.stream(items).map(item -> item == null || item.getType().isAir() ? null : item.clone()).toArray(ItemStack[]::new);
	}

	private static String[] pack(ItemStack[] items) {
		return Arrays.stream(items).map(item -> item == null ? null : Base64.getEncoder().encodeToString(item.serializeAsBytes())).toArray(String[]::new);
	}

	private static List<Shown> show(ItemStack[] items) {
		var text = PlainTextComponentSerializer.plainText();
		var shown = new ArrayList<Shown>();
		for (int slot = 0; slot < items.length; slot++) {
			if (items[slot] == null) continue;
			var meta = items[slot].getItemMeta();
			var name = meta.displayName();
			var lore = meta.lore();
			var enchants = new TreeMap<String, Integer>();
			meta.getEnchants().forEach((enchant, level) -> enchants.put(enchant.getKey().getKey(), level));
			shown.add(new Shown(slot, items[slot].getType().getKey().getKey(), items[slot].getAmount(), name == null ? null : text.serialize(name),
					lore == null ? List.of() : lore.stream().map(text::serialize).toList(), enchants));
		}
		return shown;
	}
}
