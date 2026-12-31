package org.lazberry.rehearsal.helper;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** The player restore tool of one server: its switch, its saves, and what waits to be restored. All of it is files, so the server may be off. */
final class Players {
	private static final Pattern SAVE = Pattern.compile("(\\d{13})-([a-z]+)\\.json\\.gz");
	private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
	/** They put their own copy of the inventory over a restored one. HuskSync is handled by the plugin. */
	private static final Pattern SYNC = Pattern.compile("(?i).*(PlayerDataBridge|InvSync|InventoryBridge|InventorySync|PlayerDataSync|PlayerSync).*\\.jar");

	/** @param waiting the restore that waits for this player, or null */
	record Player(String uuid, String name, long last, JsonObject waiting) {}

	record Save(String file, long time, String cause) {}

	private final Path plugins, data;

	Players(String server) {
		plugins = Path.of(server, "plugins");
		data = plugins.resolve("ServerTools");
	}

	boolean on() throws IOException {
		Path file = data.resolve("config.json");
		return Files.exists(file) && Helper.text(JsonParser.parseString(Files.readString(file)).getAsJsonObject(), "playerRestore").equals("true");
	}

	/** Whether that running server has loaded the plugin. */
	boolean loadedBy(long pid) throws IOException {
		Path file = data.resolve("running");
		return Files.exists(file) && Files.readString(file).equals(Long.toString(pid));
	}

	void turn(boolean on, Path jar) throws IOException {
		if (on) {
			if (!Files.exists(plugins.resolveSibling("server.properties"))) throw new IOException("플레이어 복구는 Paper 서버에서만 쓸 수 있습니다.");
			Files.createDirectories(data);
			try (var jars = Files.newDirectoryStream(plugins, "*.jar")) {
				for (Path other : jars)
					if (SYNC.matcher(other.getFileName().toString()).matches())
						throw new IOException("인벤토리를 동기화하는 플러그인과 함께 쓸 수 없습니다: " + other.getFileName() + "\nHuskSync만 지원합니다.");
			}
			install(jar);
		} else if (!Files.exists(data)) return;
		Helper.write(data.resolve("config.json"), "{\"playerRestore\":" + on + "}");
	}

	/** Brings the plugin of a server that uses it to this version. A running server keeps the file it has opened. */
	void update(Path jar) throws IOException {
		if (on()) install(jar);
	}

	private void install(Path jar) throws IOException {
		Path installed = plugins.resolve("ServerTools.jar");
		if (Files.exists(installed) && Files.mismatch(jar, installed) == -1) return;
		Path next = plugins.resolve("ServerTools.jar.new");
		Files.copy(jar, next, StandardCopyOption.REPLACE_EXISTING);
		Files.move(next, installed, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	/** Last seen first. */
	List<Player> players() throws IOException {
		var players = new ArrayList<Player>();
		if (!Files.isDirectory(data.resolve("players"))) return players;
		try (var folders = Files.newDirectoryStream(data.resolve("players"), folder -> UUID.matcher(folder.getFileName().toString()).matches())) {
			for (Path folder : folders) {
				String uuid = folder.getFileName().toString();
				var saves = saves(uuid);
				Path name = folder.resolve("name");
				if (!saves.isEmpty()) players.add(new Player(uuid, Files.exists(name) ? Files.readString(name) : uuid, saves.getFirst().time, waiting(uuid)));
			}
		}
		players.sort(Comparator.comparingLong(Player::last).reversed());
		return players;
	}

	/** Newest first. */
	List<Save> saves(String uuid) throws IOException {
		var saves = new ArrayList<Save>();
		try (var files = Files.newDirectoryStream(folder(uuid))) {
			for (Path file : files) {
				var name = SAVE.matcher(file.getFileName().toString());
				if (name.matches()) saves.add(new Save(name.group(), Long.parseLong(name.group(1)), name.group(2)));
			}
		}
		saves.sort(Comparator.comparingLong(Save::time).reversed());
		return saves;
	}

	/** What the app shows of a save: everything but the items as the game stores them. */
	JsonObject save(String uuid, String save) throws IOException {
		try (var in = new InputStreamReader(new GZIPInputStream(Files.newInputStream(file(uuid, save))), StandardCharsets.UTF_8)) {
			var json = JsonParser.parseReader(in).getAsJsonObject();
			json.remove("inventory");
			json.remove("ender");
			return json;
		}
	}

	/** Leaves it for the plugin, which does it once the player is there. A newer choice replaces the older one. */
	void restore(String uuid, String save, String part) throws IOException {
		if (!on()) throw new IOException("플레이어 복구가 꺼져 있습니다. 설정에서 켜 주세요.");
		if (!List.of("ITEMS", "MONEY", "ALL").contains(part)) throw new IOException("모르는 요청입니다: " + part);
		if (part.equals("MONEY") && !save(uuid, save).has("money")) throw new IOException("이 기록에는 돈이 없습니다.");
		file(uuid, save);
		var order = new JsonObject();
		order.addProperty("save", save);
		order.addProperty("part", part);
		order.addProperty("asked", System.currentTimeMillis()); // so the same choice made again is another order
		Files.createDirectories(data.resolve("pending"));
		Helper.write(order(uuid), new Gson().toJson(order));
	}

	void cancel(String uuid) throws IOException {
		folder(uuid);
		if (!Files.deleteIfExists(order(uuid))) throw new IOException("이미 복구했거나 취소한 요청입니다.");
	}

	private JsonObject waiting(String uuid) throws IOException {
		return Files.exists(order(uuid)) ? JsonParser.parseString(Files.readString(order(uuid))).getAsJsonObject() : null;
	}

	private Path order(String uuid) { return data.resolve("pending").resolve(uuid + ".json"); }

	private Path folder(String uuid) throws IOException {
		if (!UUID.matcher(uuid).matches() || !Files.isDirectory(data.resolve("players").resolve(uuid))) throw new IOException("기록이 없는 플레이어입니다.");
		return data.resolve("players").resolve(uuid);
	}

	private Path file(String uuid, String save) throws IOException {
		if (!SAVE.matcher(save).matches() || !Files.exists(folder(uuid).resolve(save))) throw new IOException("없는 기록입니다.");
		return folder(uuid).resolve(save);
	}
}
