package org.lazberry.rehearsal.helper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

/** The registered servers and what can be asked of them. */
final class Helper {
	static final Path SERVICE = Path.of("/etc/systemd/system/mc-helper.service");
	/** What must not come between the steps of a deploy. Those say so themselves. */
	private static final Set<String> ALONE = Set.of("start", "stop", "restart", "kill", "autoRestart", "remove", "deploy", "revert");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	record View(String id, String name, String folder, String command, String stop, boolean autoRestart, GameServer.Status status,
	            long startedAt, double cpu, long memoryMb, String problem, boolean busy) {}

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
		if (ALONE.contains(op) && !request.has("deploy") && server(request).busy()) throw new IOException("배포가 진행 중입니다. 끝난 뒤에 하세요.");
		switch (op) {
			case "state" -> {
				var server = servers.get(text(request, "id"));
				var views = new ArrayList<View>();
				for (var each : servers.values()) views.add(view(each));
				return new State(views,
						server == null ? null : server.console(request.has("from") ? request.get("from").getAsLong() : -1), Files.exists(SERVICE), totalMemoryMb(), System.currentTimeMillis());
			}
			case "found" -> {
				return Finder.find(List.of(Path.of(System.getProperty("user.home")), Path.of("/opt"), Path.of("/srv")),
						servers.values().stream().map(server -> server.entry.folder()).toList(), totalMemoryMb());
			}
			case "rehearsal" -> { return rehearsal(server(request).entry); }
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
			case "deploys" -> { return deploys(server(request).entry); }
			case "deploy", "revert" -> deploy(op, server(request), request);
			case "free" -> server(request).checkFree();
			case "freeze" -> {
				if (!text(request, "line").matches("\\d{1,9}")) throw new IOException("모르는 요청입니다: " + op);
				server(request).freeze(Long.parseLong(text(request, "line")));
			}
			case "thaw" -> server(request).thaw(!text(request, "line").equals("keep"));
			case "start" -> server(request).start();
			case "stop" -> server(request).stop(false);
			case "restart" -> server(request).stop(true);
			case "kill" -> server(request).kill();
			case "send" -> server(request).send(text(request, "line"));
			default -> throw new IOException("모르는 요청입니다: " + op);
		}
		return "";
	}

	private static long totalMemoryMb() {
		return ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize() >> 20;
	}

	private GameServer server(JsonObject request) throws IOException {
		var server = servers.get(text(request, "id"));
		if (server == null) throw new IOException("등록되지 않은 서버입니다.");
		return server;
	}

	private static View view(GameServer server) throws IOException {
		var entry = server.entry;
		return new View(entry.id(), entry.name(), entry.folder(), entry.command(), entry.stop(), entry.autoRestart(), server.status(),
				server.startedAt(), server.cpu(), server.memoryMb(), server.problem, server.busy());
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

	/** How to rehearse a server. @param config and work are what the engine gets; @param problem why it cannot be done, or null */
	record Plan(String config, String work, int plugins, boolean databases, String problem) {}

	/** Uses the settings someone wrote for this server, or makes them from its start command. */
	private Plan rehearsal(GameServer.Entry entry) throws IOException {
		Path server = Path.of(entry.folder()), lab = folder.getParent(), own = lab.resolve("config.json");
		int plugins = 0;
		if (Files.isDirectory(server.resolve("plugins")))
			try (var jars = Files.newDirectoryStream(server.resolve("plugins"), "*.jar")) {
				for (Path ignored : jars) plugins++;
			}
		if (Files.exists(own)) {
			var config = JsonParser.parseString(Files.readString(own)).getAsJsonObject();
			if (text(config, "server").equals(entry.folder()))
				return new Plan("config.json", text(config, "work"), plugins, config.has("mysql") || config.has("redis"), null);
		}
		if (!Files.exists(server.resolve("server.properties"))) return no(plugins, "Velocity 같은 프록시 서버는 아직 리허설할 수 없습니다.");
		var words = GameServer.words(entry.command());
		int jar = words.indexOf("-jar");
		if (jar < 1 || jar + 1 >= words.size() || !words.getFirst().matches("(.*/)?java"))
			return no(plugins, "시작 명령이 java로 시작하고 -jar가 있어야 리허설할 수 있습니다.\n지금 명령: " + entry.command());
		if (words.stream().noneMatch(word -> word.startsWith("-Xmx"))) return no(plugins, "시작 명령에 -Xmx로 최대 메모리를 적어야 리허설할 수 있습니다.\n지금 명령: " + entry.command());
		Path java = java(words.getFirst());
		if (java == null) return no(plugins, "Java를 찾지 못했습니다: " + words.getFirst());
		// shortcut: databases are blocked but not copied for servers without their own config.json; add a settings page before 1.0.
		String work = lab.resolve("work-" + entry.id()).toString();
		Path file = run(entry.id()).resolve("rehearsal.json");
		var config = new LinkedHashMap<String, Object>();
		config.put("server", entry.folder());
		config.put("java", java.toString());
		config.put("jar", words.get(jar + 1));
		config.put("jvmArgs", words.subList(1, jar));
		config.put("work", work);
		write(file, GSON.toJson(config));
		return new Plan(lab.relativize(file).toString(), work, plugins, false, null);
	}

	/** The newest first, as the engine recorded them. */
	private List<JsonObject> deploys(GameServer.Entry entry) throws IOException {
		var deploys = new ArrayList<JsonObject>();
		String work = rehearsal(entry).work();
		if (work == null || !Files.isDirectory(Path.of(work, "deploys"))) return deploys;
		try (var folders = Files.newDirectoryStream(Path.of(work, "deploys"), folder -> Files.exists(folder.resolve("deploy.json")))) {
			for (Path one : folders) deploys.add(JsonParser.parseString(Files.readString(one.resolve("deploy.json"))).getAsJsonObject());
		}
		deploys.sort((a, b) -> text(b, "id").compareTo(text(a, "id")));
		return deploys;
	}

	/** Starts the engine apart from us, so the deploy ends even if the app, the connection or this helper do not last. */
	private void deploy(String op, GameServer server, JsonObject request) throws IOException {
		var plan = rehearsal(server.entry);
		if (plan.config() == null) throw new IOException(plan.problem());
		String engine = text(request, "engine"), what = text(request, "what");
		if (!engine.matches("engine-[0-9a-f]{16}") || !what.matches("\\d{8}-\\d{6}-\\d{3}")) throw new IOException("없는 기록입니다.");
		var command = new ArrayList<>(List.of("setsid", "bash", "-c", "umask 022; [ \"$1\" = config.json ] && [ -f env.sh ] && . ./env.sh; engine=$2; shift 2; exec java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp \"$engine/*\" org.lazberry.rehearsal.engine.Main \"$@\"",
				"deploy", plan.config(), engine, op, "--config", plan.config(), "--helper", folder.toString(), "--server", server.entry.id(),
				op.equals("deploy") ? "--rehearsal" : "--deploy", what));
		for (String time : List.of("notice", "start", "watch"))
			if (text(request, time).matches("\\d{1,3}")) command.addAll(List.of("--" + time, text(request, time)));
		Path log = run(server.entry.id()).resolve("deploy.log");
		var process = new ProcessBuilder(command).directory(folder.getParent().toFile()).redirectInput(new java.io.File("/dev/null"))
				.redirectErrorStream(true).redirectOutput(log.toFile()).start();
		server.hold(process.toHandle());
		// A refusal comes within moments and leaves no record that could show it.
		try {
			if (process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 3)
				throw new IOException(Files.readString(log).strip().replaceFirst("^중단: ", ""));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static Plan no(int plugins, String problem) { return new Plan(null, null, plugins, false, problem); }

	private static Path java(String name) throws IOException {
		if (name.contains("/")) return Files.isExecutable(Path.of(name)) ? Path.of(name).toRealPath() : null;
		for (String place : System.getenv("PATH").split(":"))
			if (Files.isExecutable(Path.of(place, name))) return Path.of(place, name).toRealPath();
		return null;
	}

	private Path run(String id) { return folder.resolve("run").resolve(id); }

	private void save() throws IOException { write(folder.resolve("servers.json"), GSON.toJson(servers.values().stream().map(server -> server.entry).toList())); }

	static String text(JsonObject from, String name) {
		return from.has(name) && from.get(name).isJsonPrimitive() ? from.get(name).getAsString() : "";
	}

	/** Never leaves half a file behind. */
	static void write(Path file, String text) throws IOException {
		Path next = file.resolveSibling(file.getFileName() + ".new");
		Files.writeString(next, text);
		Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}
}
