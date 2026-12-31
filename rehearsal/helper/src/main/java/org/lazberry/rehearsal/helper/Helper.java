package org.lazberry.rehearsal.helper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The registered servers and what can be asked of them. */
final class Helper {
	static final Path SERVICE = Path.of("/etc/systemd/system/mc-helper.service");
	private static final Path MCSM = Path.of("/opt/mcsmanager/daemon/data/InstanceConfig");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	record View(String id, String name, String folder, String command, String stop, boolean autoRestart, GameServer.Status status,
	            long startedAt, double cpu, long memoryMb, String problem) {}

	/** @param boot whether the helper starts with the computer; @param now this computer's clock */
	record State(List<View> servers, GameServer.Chunk console, boolean boot, long totalMemoryMb, long now) {}

	private final Path folder;
	private final Map<String, GameServer> servers = new LinkedHashMap<>();

	Helper(Path folder) throws IOException {
		this.folder = folder;
		Path file = folder.resolve("servers.json");
		if (Files.exists(file))
			for (var entry : GSON.fromJson(Files.readString(file), GameServer.Entry[].class)) servers.put(entry.id(), new GameServer(entry, run(entry.id())));
	}

	synchronized void tick() {
		for (var server : servers.values()) {
			try {
				server.tick();
			} catch (IOException | RuntimeException e) {
				e.printStackTrace(); // the others still need their turn
			}
		}
	}

	/** @return what the answer to the request holds */
	synchronized Object answer(JsonObject request) throws IOException {
		String op = text(request, "op");
		switch (op) {
			case "state" -> {
				var server = servers.get(text(request, "id"));
				return new State(servers.values().stream().map(Helper::view).toList(),
						server == null ? null : server.console(request.has("from") ? request.get("from").getAsLong() : -1), Files.exists(SERVICE),
						((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize() >> 20, System.currentTimeMillis());
			}
			case "found" -> { return found(); }
			case "add" -> { return add(request); }
			case "remove" -> {
				var server = server(request);
				if (server.alive()) throw new IOException("서버를 끈 뒤에 뺄 수 있습니다.");
				servers.remove(server.entry.id());
				save();
				return "";
			}
			case "autoRestart" -> {
				var server = server(request);
				var old = server.entry;
				server.entry = new GameServer.Entry(old.id(), old.name(), old.folder(), old.command(), old.stop(), request.get("on").getAsBoolean());
				save();
			}
			case "start" -> server(request).start();
			case "stop" -> server(request).stop(false);
			case "restart" -> server(request).stop(true);
			case "kill" -> server(request).kill();
			case "send" -> server(request).send(text(request, "line"));
			default -> throw new IOException("모르는 요청입니다: " + op);
		}
		return "";
	}

	private GameServer server(JsonObject request) throws IOException {
		var server = servers.get(text(request, "id"));
		if (server == null) throw new IOException("등록되지 않은 서버입니다.");
		return server;
	}

	private static View view(GameServer server) {
		var entry = server.entry;
		return new View(entry.id(), entry.name(), entry.folder(), entry.command(), entry.stop(), entry.autoRestart(), server.status(),
				server.startedAt(), server.cpu(), server.memoryMb(), server.problem);
	}

	private String add(JsonObject request) throws IOException {
		String name = text(request, "name").strip(), command = text(request, "command").strip(), stop = text(request, "stop").strip();
		if (name.isEmpty() || name.length() > 60) throw new IOException("이름을 60자 이내로 적어 주세요.");
		Path path = Path.of(text(request, "folder").strip());
		if (!path.isAbsolute() || !Files.isDirectory(path)) throw new IOException("서버컴에 없는 폴더입니다: " + path);
		String real = path.toRealPath().toString();
		if (servers.values().stream().anyMatch(other -> other.entry.folder().equals(real))) throw new IOException("이미 등록한 폴더입니다: " + real);
		if (GameServer.words(command).isEmpty()) throw new IOException("시작 명령을 적어 주세요.");
		if (stop.isEmpty()) stop = "stop";
		var entry = new GameServer.Entry(UUID.randomUUID().toString(), name, real, command, stop, false);
		servers.put(entry.id(), new GameServer(entry, run(entry.id())));
		save();
		return entry.id();
	}

	/** Minecraft servers MCSManager knows and we do not. Only reads. */
	private List<Map<String, String>> found() throws IOException {
		var found = new ArrayList<Map<String, String>>();
		if (!Files.isReadable(MCSM)) return found;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(MCSM, "*.json")) {
			for (Path file : files) {
				try {
					var config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
					String folder = text(config, "cwd");
					if (!text(config, "type").startsWith("minecraft/java") || servers.values().stream().anyMatch(server -> server.entry.folder().equals(folder))) continue;
					found.add(Map.of("name", text(config, "nickname"), "folder", folder, "command", text(config, "startCommand"), "stop", text(config, "stopCommand")));
				} catch (IOException | RuntimeException e) {
					// Not one of theirs.
				}
			}
		}
		found.sort((a, b) -> a.get("name").compareToIgnoreCase(b.get("name")));
		return found;
	}

	private Path run(String id) { return folder.resolve("run").resolve(id); }

	private void save() throws IOException { write(folder.resolve("servers.json"), GSON.toJson(servers.values().stream().map(server -> server.entry).toList())); }

	private static String text(JsonObject from, String name) {
		return from.has(name) && from.get(name).isJsonPrimitive() ? from.get(name).getAsString() : "";
	}

	/** Never leaves half a file behind. */
	static void write(Path file, String text) throws IOException {
		Path next = file.resolveSibling(file.getFileName() + ".new");
		Files.writeString(next, text);
		Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}
}
