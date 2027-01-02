package org.lazberry.rehearsal.helper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** The registered servers and what can be asked of them. */
final class Helper {
	static final Path SERVICE = Path.of("/etc/systemd/system/mc-helper.service");
	/** What must not come between the steps of a deploy. Those say so themselves. */
	private static final Set<String> ALONE = Set.of("start", "stop", "restart", "kill", "autoRestart", "tool", "remove", "deploy", "revert", "configure",
			"fileWrite", "fileMode", "fileFolder", "fileRename", "fileMove", "fileDelete", "filePlace", "fileUnzip");
	/** The plugin that goes into the servers lies next to our own jar. */
	static final Path TOOLS = Path.of(java.net.URI.create(Helper.class.getProtectionDomain().getCodeSource().getLocation().toString())).resolveSibling("server-tools.jar");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/**
	 * @param tools those of the plugin that are on; @param toolsLoaded whether the running server has the plugin that the tools need
	 * @param backup whether backups are made by themselves; @param backupJob backup, restore or null; @param lastBackup 0 for none
	 */
	record View(String id, String name, String folder, String command, String stop, boolean autoRestart, GameServer.Status status, boolean restarting,
	            long startedAt, double cpu, long memoryMb, String problem, boolean busy, Set<String> tools, boolean toolsLoaded,
	            boolean backup, int backupHours, int backupKeep, String backupJob, long backupWritten, long lastBackup, String backupProblem, String backupFolder) {}

	/** @param boot whether the helper starts with the computer; @param now this computer's clock; @param making or null */
	record State(List<View> servers, GameServer.Chunk console, boolean boot, long totalMemoryMb, long now, Making making) {}

	/** The server being made, or the last one. @param problem why it was not made, or null; @param id once it is there */
	record Making(String name, String step, int percent, String problem, String id) {}

	/** What the page for a new server starts with. */
	record Options(Map<String, Maker.Offer> kinds, int port, String home) {}

	record Folders(String path, String parent, List<String> folders) {}

	private final Path folder;
	private final Map<String, GameServer> servers = new LinkedHashMap<>();
	private final Map<String, Backups> backups = new HashMap<>();
	private final Maker maker;
	private volatile Making making;

	Helper(Path folder) throws IOException { this(folder, new Maker(Maker.PAPER_MC, Maker.PURPUR_MC)); }

	Helper(Path folder, Maker maker) throws IOException {
		this.folder = folder;
		this.maker = maker;
		Path file = folder.resolve("servers.json");
		if (Files.exists(file))
			for (var entry : GSON.fromJson(Files.readString(file), GameServer.Entry[].class)) servers.put(entry.id(), new GameServer(entry, run(entry.id())));
	}

	synchronized void tick() {
		for (var server : servers.values()) {
			try {
				server.tick();
				backups(server).tick();
			} catch (IOException | RuntimeException e) {
				e.printStackTrace(); // the others still need their turn
			}
		}
	}

	/** @return what the answer to the request holds */
	Object answer(JsonObject request) throws IOException {
		if (!text(request, "op").equals("options")) return locked(request);
		var kinds = maker.offers(); // may take seconds, and the servers need their turn
		synchronized (this) {
			return new Options(kinds, freePort(), System.getProperty("user.home"));
		}
	}

	private synchronized Object locked(JsonObject request) throws IOException {
		String op = text(request, "op");
		if (ALONE.contains(op) && !request.has("deploy") && server(request).busy()) throw new IOException("A deploy is running. Try again when it is done.");
		if (ALONE.contains(op) && backups(server(request)).restoring()) throw new IOException("A backup is being restored. Try again when it is done.");
		switch (op) {
			case "state" -> {
				var server = servers.get(text(request, "id"));
				var views = new ArrayList<View>();
				for (var each : servers.values()) views.add(view(each));
				return new State(views,
						server == null ? null : server.console(request.has("from") ? request.get("from").getAsLong() : -1), Files.exists(SERVICE), totalMemoryMb(), System.currentTimeMillis(), making);
			}
			case "console" -> { return server(request).console(request.get("from").getAsLong()); } // asked ten times a second, so nothing else
			case "found" -> {
				return Finder.find(List.of(Path.of(System.getProperty("user.home")), Path.of("/opt"), Path.of("/srv")),
						servers.values().stream().map(server -> server.entry.folder()).toList(), totalMemoryMb());
			}
			case "rehearsal" -> { return rehearsal(server(request).entry); }
			case "add" -> { return add(request); }
			case "create" -> create(request);
			case "folders" -> { return folders(Path.of(text(request, "path"))); }
			case "remove" -> {
				var server = server(request);
				if (server.alive()) throw new IOException("Stop the server before you remove it.");
				if (backups(server).job() != null) throw new IOException("A backup is being made. You can remove the server when it is done.");
				servers.remove(server.entry.id());
				backups.remove(server.entry.id());
				save();
				return "";
			}
			case "autoRestart" -> {
				var server = server(request);
				server.entry = server.entry.autoRestart(request.get("on").getAsBoolean());
				save();
			}
			case "backup" -> {
				var server = server(request);
				server.entry = request.get("on").getAsBoolean() ? server.entry.backups(Backups.HOURS, Backups.KEEP) : server.entry.backups(0, 0);
				save();
			}
			case "backupPlan" -> {
				String hours = text(request, "hours"), keep = text(request, "keep");
				if (!hours.matches("\\d{1,3}") || !keep.matches("\\d{1,3}") || Integer.parseInt(hours) == 0 || Integer.parseInt(keep) == 0) throw new IOException("The time between backups and the number to keep must be at least 1.");
				var server = server(request);
				if (server.entry.backupHours() == 0) throw new IOException("Automatic backups are off.");
				server.entry = server.entry.backups(Integer.parseInt(hours), Integer.parseInt(keep));
				save();
			}
			case "backups" -> { return backups(server(request)).list(); }
			case "backupNow" -> backups(server(request)).now();
			case "restoreBackup" -> backups(server(request)).restore(text(request, "what"));
			case "deleteBackup" -> backups(server(request)).delete(text(request, "what"));
			case "tool" -> {
				if (!Tools.ALL.contains(text(request, "tool"))) throw new IOException("Unknown feature: " + text(request, "tool"));
				var entry = server(request).entry;
				String problem = request.get("on").getAsBoolean() ? notLikePaper(entry) : null;
				if (problem != null) throw new IOException(problem);
				new Tools(entry.folder()).turn(text(request, "tool"), request.get("on").getAsBoolean(), TOOLS);
			}
			case "performance" -> {
				String hours = text(request, "hours");
				if (!hours.matches("\\d{1,3}")) throw new IOException("Unknown request: " + op);
				return Performance.read(new Tools(server(request).entry.folder()).performance(), Integer.parseInt(hours), System.currentTimeMillis());
			}
			case "config" -> { return server(request).config(); }
			case "configure" -> configure(server(request), request);
			case "fileList" -> { return files(request).list(text(request, "path")); }
			case "fileRead" -> { return files(request).read(text(request, "path")); }
			case "filePack" -> { return files(request).pack(paths(request)); }
			case "fileUnzip" -> { return files(request).zipped(text(request, "path")); }
			case "fileWrite" -> {
				if (text(request, "path").equals("server.properties") && server(request).alive())
					throw new IOException("The running server would overwrite this file. Use the settings tab, or stop the server first.");
				return files(request).write(text(request, "path"), text(request, "text"), request.get("time").getAsLong());
			}
			case "fileMode" -> files(request).mode(text(request, "path"), text(request, "mode"), request.get("inside").getAsBoolean());
			case "fileFolder" -> files(request).folder(text(request, "path"));
			case "fileRename" -> files(request).rename(text(request, "path"), text(request, "name"));
			case "fileMove" -> files(request).move(paths(request), text(request, "to"));
			case "fileDelete" -> files(request).delete(paths(request));
			case "filePlace" -> {
				if (!text(request, "upload").matches("[0-9a-f-]{36}")) throw new IOException("Unknown request: " + op);
				files(request).place(folder.resolve("uploads").resolve(text(request, "upload")), text(request, "path"), request.get("replace").getAsBoolean());
			}
			case "plugins" -> { return grounds(server(request).entry); }
			case "deploys" -> { return deploys(server(request).entry); }
			case "seen" -> { return seen(server(request).entry); }
			case "deploy", "revert" -> deploy(op, server(request), request);
			case "free" -> server(request).checkFree();
			case "freeze" -> {
				if (!text(request, "line").matches("\\d{1,9}")) throw new IOException("Unknown request: " + op);
				server(request).freeze(Long.parseLong(text(request, "line")));
			}
			case "thaw" -> server(request).thaw(!text(request, "line").equals("keep"));
			case "start" -> server(request).start();
			case "stop" -> server(request).stop(false);
			case "restart" -> server(request).stop(true);
			case "kill" -> server(request).kill();
			case "send" -> server(request).send(text(request, "line"));
			default -> throw new IOException("Unknown request: " + op);
		}
		return "";
	}

	private static long totalMemoryMb() {
		return ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize() >> 20;
	}

	private GameServer server(JsonObject request) throws IOException {
		var server = servers.get(text(request, "id"));
		if (server == null) throw new IOException("This server is not registered.");
		return server;
	}

	private ServerFiles files(JsonObject request) throws IOException { return new ServerFiles(server(request).entry.folder()); }

	private static List<String> paths(JsonObject request) throws IOException {
		var paths = new ArrayList<String>();
		if (request.has("paths")) for (var path : request.getAsJsonArray("paths")) paths.add(path.getAsString());
		if (paths.isEmpty()) throw new IOException("Nothing is selected.");
		return paths;
	}

	private Backups backups(GameServer server) throws IOException {
		var its = backups.get(server.entry.id());
		if (its == null) backups.put(server.entry.id(), its = new Backups(server, this));
		return its;
	}

	private View view(GameServer server) throws IOException {
		var entry = server.entry;
		var tools = new Tools(entry.folder());
		var backups = backups(server);
		return new View(entry.id(), entry.name(), entry.folder(), entry.command(), entry.stop(), entry.autoRestart(), server.status(), server.restarting(),
				server.startedAt(), server.cpu(), server.memoryMb(), server.problem, server.busy(), tools.on(), server.alive() && tools.loadedBy(server.pid()),
				entry.backupHours() > 0, entry.backupHours(), entry.backupKeep(), backups.job(), backups.written(), backups.last(), backups.problem(), backups.folder());
	}

	static String name(JsonObject from) throws IOException {
		String name = text(from, "name").strip();
		if (name.isEmpty() || name.length() > 60) throw new IOException("Enter a name of up to 60 characters.");
		return name;
	}

	private String add(JsonObject request) throws IOException {
		String name = name(request), command = text(request, "command").strip(), stop = text(request, "stop").strip();
		Path path = Path.of(text(request, "folder").strip());
		if (!path.isAbsolute() || !Files.isDirectory(path)) throw new IOException("This folder does not exist on the computer: " + path);
		if (GameServer.words(command).isEmpty()) throw new IOException("Enter a start command.");
		return register(name, path, command, stop.isEmpty() ? "stop" : stop, false);
	}

	private String register(String name, Path folder, String command, String stop, boolean autoRestart) throws IOException {
		String real = folder.toRealPath().toString();
		if (servers.values().stream().anyMatch(other -> other.entry.folder().equals(real))) throw new IOException("This folder is already registered: " + real);
		var entry = new GameServer.Entry(UUID.randomUUID().toString(), name, real, command, stop, autoRestart, 0, 0);
		servers.put(entry.id(), new GameServer(entry, run(entry.id())));
		save();
		return entry.id();
	}

	/** Checks everything it can right away; the rest goes on without the app and shows in the state. */
	private void create(JsonObject request) throws IOException {
		if (making != null && making.problem == null && making.id == null) throw new IOException("Another server is being created. Try again when it is done.");
		var order = Maker.Order.read(request, totalMemoryMb());
		boolean autoRestart = text(request, "autoRestart").equals("true");
		var wanted = Tools.ALL.stream().filter(tool -> List.of("paper", "purpur").contains(order.kind()) && text(request, tool).equals("true")).toList();
		for (var other : servers.values())
			if (order.folder().startsWith(other.entry.folder())) throw new IOException("This is inside the folder of another server: " + other.entry.name());
		checkPort(order.port(), null);
		making = new Making(order.name(), "Checking the version", 0, null, null);
		Path jar = folder.resolve("new-server.jar");
		Thread.ofPlatform().daemon().start(() -> {
			try {
				String java = maker.fetch(order, jar, percent -> making = new Making(order.name(), "Downloading the server", percent, null, null));
				synchronized (this) {
					Maker.build(order, jar);
					for (String tool : wanted) new Tools(order.folder().toString()).turn(tool, true, TOOLS);
					String id = register(order.name(), order.folder(), Maker.command(order, java), order.proxy() ? "shutdown" : "stop", autoRestart);
					if (text(request, "backup").equals("true")) {
						var made = servers.get(id);
						made.entry = made.entry.backups(Backups.HOURS, Backups.KEEP);
						save();
					}
					making = new Making(order.name(), "Done", 100, null, id);
				}
			} catch (IOException | RuntimeException e) {
				making = new Making(order.name(), making.step, making.percent, e.getMessage() == null ? e.toString() : e.getMessage(), null);
			} finally {
				jar.toFile().delete();
			}
		});
	}

	/** @param own the server that may have it already, or null */
	private void checkPort(int port, GameServer own) throws IOException {
		for (var other : servers.values()) {
			var address = other == own ? null : GameServer.address(Path.of(other.entry.folder()));
			if (address != null && address.getPort() == port) throw new IOException(other.entry.name() + " already uses this port: " + port);
		}
	}

	/** Changes only what the request names. A running server goes on with the old settings until it starts again. */
	private void configure(GameServer server, JsonObject request) throws IOException {
		int port = 0;
		String command = server.entry.command();
		if (request.has("memory")) command = Config.memory(command, Maker.Order.number(request, "memory", "Memory (GB)", 1, (int) Math.max(1, totalMemoryMb() >> 10)));
		if (request.has("port")) checkPort(port = Maker.Order.number(request, "port", "Port", 1024, 65535), server);
		server.configure(port, request.has("values") ? request.getAsJsonObject("values") : new JsonObject());
		server.entry = server.entry.command(command);
		save();
	}

	/** The first port from the usual one on that no server here is set to and nothing uses now. */
	private int freePort() throws IOException {
		var taken = new HashSet<Integer>();
		for (var server : servers.values()) {
			var address = GameServer.address(Path.of(server.entry.folder()));
			if (address != null) taken.add(address.getPort());
		}
		for (int port = 25565; ; port++) {
			if (taken.contains(port)) continue;
			try (var ignored = new ServerSocket(port)) {
				return port;
			} catch (IOException e) {
				if (port == 65535) throw e;
			}
		}
	}

	/** What to choose from in a folder, or in the nearest one that is there. */
	private static Folders folders(Path path) throws IOException {
		if (!path.isAbsolute()) path = Path.of(System.getProperty("user.home"));
		path = path.normalize();
		while (!Files.isDirectory(path) || !Files.isReadable(path)) path = path.getParent();
		try (var all = Files.list(path)) {
			return new Folders(path.toString(), path.getParent() == null ? null : path.getParent().toString(),
					all.filter(Files::isDirectory).map(folder -> folder.getFileName().toString()).filter(name -> !name.startsWith(".")).sorted(String.CASE_INSENSITIVE_ORDER).toList());
		}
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
		if (!Files.exists(server.resolve("server.properties"))) return no(plugins, "Proxies such as Velocity cannot be rehearsed yet.");
		String problem = notLikePaper(entry);
		if (problem != null) return no(plugins, problem);
		var words = GameServer.words(entry.command());
		int jar = words.indexOf("-jar");
		if (jar < 1 || jar + 1 >= words.size() || !words.getFirst().matches("(.*/)?java"))
			return no(plugins, "A rehearsal needs a start command that begins with java and has -jar.\nCurrent command: " + entry.command());
		if (words.stream().noneMatch(word -> word.startsWith("-Xmx"))) return no(plugins, "A rehearsal needs a memory limit (-Xmx) in the start command.\nCurrent command: " + entry.command());
		Path java = java(words.getFirst());
		if (java == null) return no(plugins, "Java was not found: " + words.getFirst());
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

	/** The version deployed last, if it is still in place, with the warnings and errors from before it. Empty if there is nothing to compare with. */
	private Object seen(GameServer.Entry entry) throws IOException {
		var last = deploys(entry).stream().filter(deploy -> deploy.get("changed").getAsBoolean()).findFirst().orElse(null);
		if (last == null || !text(last, "outcome").equals("DONE")) return "";
		Path file = Path.of(rehearsal(entry).work(), "deploys", text(last, "id"), "seen.json");
		if (!Files.exists(file)) return "";
		var seen = new JsonObject();
		seen.add("at", last.get("startedAt"));
		seen.add("plugin", last.get("plugin"));
		seen.add("version", last.get("newVersion"));
		seen.add("lines", JsonParser.parseString(Files.readString(file)));
		return seen;
	}

	/** Starts the engine apart from us, so the deploy ends even if the app, the connection or this helper do not last. */
	private void deploy(String op, GameServer server, JsonObject request) throws IOException {
		var plan = rehearsal(server.entry);
		if (plan.config() == null) throw new IOException(plan.problem());
		String engine = text(request, "engine"), what = text(request, "what");
		if (!engine.matches("engine-[0-9a-f]{16}") || !what.matches("\\d{8}-\\d{6}-\\d{3}")) throw new IOException("There is no such record.");
		var command = new ArrayList<>(List.of("setsid", "bash", "-c", "umask 022; [ \"$1\" = config.json ] && [ -f env.sh ] && . ./env.sh; engine=$2; shift 2; exec java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp \"$engine/*\" org.lazberry.rehearsal.engine.Main \"$@\"",
				"deploy", plan.config(), engine, op, "--config", plan.config(), "--helper", folder.toString(), "--server", server.entry.id(),
				op.equals("deploy") ? "--rehearsal" : "--deploy", what));
		for (String time : List.of("notice", "start", "watch"))
			if (text(request, time).matches("\\d{1,3}")) command.addAll(List.of("--" + time, text(request, time)));
		if (text(request, "language").matches("[a-z]{2}")) command.addAll(List.of("--language", text(request, "language")));
		Path log = run(server.entry.id()).resolve("deploy.log");
		var process = new ProcessBuilder(command).directory(folder.getParent().toFile()).redirectInput(new java.io.File("/dev/null"))
				.redirectErrorStream(true).redirectOutput(log.toFile()).start();
		server.hold(process.toHandle());
		// A refusal comes within moments and leaves no record that could show it.
		try {
			if (process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 3)
				throw new IOException(Files.readString(log).strip().replaceFirst("^Stopped: ", ""));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static Plan no(int plugins, String problem) { return new Plan(null, null, plugins, false, problem); }

	/** @param kind the file in the JAR that the text is from */
	record Described(String file, String kind, String text) {}

	/** What decides whether a plugin can load here. @param minecraft empty and @param java 0 when unknown */
	record Grounds(String minecraft, int java, List<Described> plugins) {}

	/** @return why our own plugins do not run there, or null. Servers that do not say what they are get the benefit of the doubt. */
	static String notLikePaper(GameServer.Entry entry) {
		var words = GameServer.words(entry.command());
		int jar = words.indexOf("-jar");
		if (jar < 0 || jar + 1 >= words.size()) return null;
		// Such as "<hash>	1.21.11	1.21.11/purpur-1.21.11.jar".
		String list = inside(Path.of(entry.folder()).resolve(words.get(jar + 1)), "META-INF/versions.list").map(Described::text).orElse("");
		return switch (list.substring(list.lastIndexOf('/') + 1).split("-")[0]) {
			case "folia" -> "This does not work on Folia yet. Folia only runs plugins that were made for it.";
			case "spigot", "craftbukkit", "server" -> "This needs Paper or a server based on it, such as Purpur.";
			default -> null;
		};
	}

	static Grounds grounds(GameServer.Entry entry) throws IOException {
		Path server = Path.of(entry.folder());
		var words = GameServer.words(entry.command());
		int jar = words.indexOf("-jar");
		String minecraft = "";
		if (jar > 0 && jar + 1 < words.size() && Files.isRegularFile(server.resolve(words.get(jar + 1))))
			minecraft = text(JsonParser.parseString(inside(server.resolve(words.get(jar + 1)), "version.json").orElse(new Described("", "", "{}")).text).getAsJsonObject(), "id");
		int version = 0;
		Path java = words.isEmpty() ? null : java(words.getFirst());
		if (java != null && Files.isReadable(java.resolveSibling("../release").normalize())) {
			var said = Pattern.compile("JAVA_VERSION=\"(\\d+)").matcher(Files.readString(java.resolveSibling("../release").normalize()));
			if (said.find()) version = Integer.parseInt(said.group(1));
		}
		var plugins = new ArrayList<Described>();
		if (Files.isDirectory(server.resolve("plugins")))
			try (var jars = Files.newDirectoryStream(server.resolve("plugins"), "*.jar")) {
				for (Path one : jars) inside(one, "paper-plugin.yml", "plugin.yml").ifPresent(plugins::add);
			}
		return new Grounds(minecraft, version, plugins);
	}

	/** The first of these files that the JAR has. Empty for a broken JAR too: the server will not load that one either. */
	private static Optional<Described> inside(Path jar, String... names) {
		try (var zip = new ZipFile(jar.toFile())) {
			for (String name : names) {
				var entry = zip.getEntry(name);
				if (entry == null) continue;
				try (var in = zip.getInputStream(entry)) {
					return Optional.of(new Described(jar.getFileName().toString(), name, new String(in.readNBytes(200_000), StandardCharsets.UTF_8)));
				}
			}
		} catch (IOException e) {
			// falls through
		}
		return Optional.empty();
	}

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
