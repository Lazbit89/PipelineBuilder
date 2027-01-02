package org.lazberry.rehearsal.helper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * One Minecraft server. It runs apart from the helper: it reads a named pipe and writes a file, so a helper that starts
 * again finds it by its process and goes on where the last one stopped. Not thread-safe; {@link Helper} locks.
 */
final class GameServer {
	enum Status { OFF, STARTING, ON, STOPPING }

	/** What should become of the server once its process ends. */
	enum Want { OFF, ON, RESTART }

	record Chunk(String text, long next, boolean reset) {}

	private static final int CHUNK = 512 << 10;
	private static final long LOG_LIMIT = 20 << 20;
	private static final int MAX_DEATHS = 3;
	private static final long DEATHS_WITHIN = 10 * 60_000;
	private static final Pattern DONE = Pattern.compile("INFO]: Done \\(");
	/** What /stop prints, from the console or a player. A crash prints "Stopping server" instead. */
	private static final Pattern STOPPED = Pattern.compile("INFO]: (\\[\\w+: )?Stopping the server]?\\s*$|INFO]: Shutting down the proxy");

	Entry entry;
	/** Why the server is not running although it should be, or null. */
	String problem;
	private final Path run, pipe, console;
	private ProcessHandle process;
	private Status status = Status.OFF;
	private Want want;
	/** Whether the start that is going on belongs to a restart that was asked for. */
	private boolean again;
	private long startedAt, scanned;
	private final ArrayDeque<Long> deaths = new ArrayDeque<>();
	private double cpu;
	private long cpuNanos, cpuAt;

	/** Picks up the server if it still runs, or starts it again if it should. */
	GameServer(Entry entry, Path run) throws IOException {
		this.entry = entry;
		this.run = run;
		pipe = run.resolve("in");
		console = run.resolve("console.log");
		Files.createDirectories(run);
		Path file = run.resolve("want");
		want = Files.exists(file) ? Want.valueOf(Files.readString(file)) : Want.OFF;
		file = run.resolve("process");
		if (Files.exists(file)) {
			String[] parts = Files.readString(file).split(" ");
			startedAt = Long.parseLong(parts[2]);
			if (identity(Long.parseLong(parts[0])).equals(parts[1])) process = ProcessHandle.of(Long.parseLong(parts[0])).orElse(null);
		}
		if (process != null) status = want != Want.ON ? Status.STOPPING : Files.exists(run.resolve("ready")) ? Status.ON : Status.STARTING;
		else if (want != Want.OFF) ended();
		else settle();
	}

	/** Its settings, with those that were saved while it runs. */
	Config.Shown config() throws IOException {
		var shown = Config.read(entry);
		var later = later();
		for (String key : later.getAsJsonObject("values").keySet()) shown.values().put(key, Helper.text(later.getAsJsonObject("values"), key));
		return later.has("port") ? new Config.Shown(shown.memoryMb(), later.get("port").getAsInt(), shown.values()) : shown;
	}

	/** A running server writes its file anew with what it started with, for one at /whitelist, so the changes are also kept until it ends. @param port 0 to leave it */
	void configure(int port, JsonObject values) throws IOException {
		Config.write(entry, port, values);
		if (process == null) return;
		var later = later();
		if (port != 0) later.addProperty("port", port);
		values.entrySet().forEach(change -> later.getAsJsonObject("values").add(change.getKey(), change.getValue()));
		write("later.json", later.toString());
	}

	private JsonObject later() throws IOException {
		Path file = run.resolve("later.json");
		return JsonParser.parseString(Files.exists(file) ? Files.readString(file) : "{\"values\":{}}").getAsJsonObject();
	}

	private void settle() throws IOException {
		if (!Files.exists(run.resolve("later.json"))) return;
		var later = later();
		try {
			Config.write(entry, later.has("port") ? later.get("port").getAsInt() : 0, later.getAsJsonObject("values"));
		} catch (IOException e) {
			problem = "Could not apply the saved settings. " + e.getMessage();
		}
		Files.delete(run.resolve("later.json"));
	}

	Status status() { return status; }

	long startedAt() { return startedAt; }

	/** Only while it is alive. */
	long pid() { return process.pid(); }

	boolean alive() { return process != null && process.isAlive(); }

	/** Percent of the whole computer. */
	double cpu() { return cpu; }

	long memoryMb() {
		if (!alive()) return 0;
		try {
			for (String line : Files.readAllLines(Path.of("/proc/" + process.pid() + "/status")))
				if (line.startsWith("VmRSS:")) return Long.parseLong(line.replaceAll("\\D", "")) >> 10;
		} catch (IOException e) {
			// It ended just now.
		}
		return 0;
	}

	/** The user's own start: forgets earlier crashes. */
	void start() throws IOException {
		if (process != null) throw new IOException("The server is already running.");
		deaths.clear();
		launch();
	}

	private void launch() throws IOException {
		Path folder = Path.of(entry.folder());
		checkFree(folder);
		new Tools(entry.folder()).update(Helper.TOOLS);
		if (Files.exists(console)) Files.move(console, run.resolve("console-previous.log"), StandardCopyOption.REPLACE_EXISTING);
		Files.createFile(console);
		Files.deleteIfExists(run.resolve("ready"));
		Files.deleteIfExists(run.resolve("frozen"));
		Files.deleteIfExists(pipe);
		makePipe();

		// setsid: ending the helper or its connection does not reach the server. <>: the pipe stays open without a writer.
		var command = new ArrayList<>(List.of("setsid", "bash", "-c", "umask 022; exec 0<>\"$1\" 1>>\"$2\" 2>&1; shift 2; exec \"$@\"", "server",
				pipe.toString(), console.toString()));
		command.addAll(words(entry.command()));
		var builder = new ProcessBuilder(command).directory(folder.toFile())
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
		builder.environment().put("LANG", "C.UTF-8"); // else Korean commands arrive broken
		builder.environment().remove("LC_ALL");
		want(Want.ON);
		process = builder.start().toHandle();
		startedAt = System.currentTimeMillis();
		write("process", process.pid() + " " + identity(process.pid()) + " " + startedAt);
		status = Status.STARTING;
		problem = null;
		scanned = 0;
		cpuAt = 0;
		cpu = 0;
	}

	private void makePipe() throws IOException {
		try {
			if (new ProcessBuilder("mkfifo", "-m", "600", pipe.toString()).start().waitFor() != 0) throw new IOException("Could not create the console: " + pipe);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		}
	}

	/** Whether a deploy has the server to itself. */
	boolean busy() throws IOException {
		Path file = run.resolve("hold");
		if (!Files.exists(file)) return false;
		String[] parts = Files.readString(file).split(" ");
		return parts[1].equals(identity(Long.parseLong(parts[0])));
	}

	/** Until that process ends. */
	void hold(ProcessHandle deploy) throws IOException { write("hold", deploy.pid() + " " + identity(deploy.pid())); }

	/** Stops the saving of worlds until that process asks for it again, or ends. */
	void freeze(long pid) throws IOException {
		if (status != Status.ON) throw new IOException("The server is not running.");
		thawIfAbandoned();
		if (Files.exists(run.resolve("frozen"))) throw new IOException("Another rehearsal or backup is copying this server.");
		String holder = identity(pid);
		if (holder.isEmpty()) throw new IOException("The program that copies the server was not found.");
		// First, or a helper that ends in between would forget it.
		write("frozen", pid + " " + holder);
		send("save-off");
	}

	/** @param save false when somebody else had turned it off */
	void thaw(boolean save) throws IOException {
		if (save && alive()) send("save-on");
		Files.deleteIfExists(run.resolve("frozen"));
	}

	boolean frozen() { return Files.exists(run.resolve("frozen")); }

	/** The one that copies may have been killed. */
	private void thawIfAbandoned() throws IOException {
		Path file = run.resolve("frozen");
		if (!Files.exists(file)) return;
		String[] parts = Files.readString(file).split(" ");
		if (!parts[1].equals(identity(Long.parseLong(parts[0])))) thaw(true);
	}

	/** Throws when a program is using the folder, the world or the port. */
	void checkFree() throws IOException {
		if (alive()) throw new IOException("The server is running.");
		checkFree(Path.of(entry.folder()));
	}

	/** Two servers in one folder would destroy the world, so anything that looks like one stops the start. */
	static void checkUnused(Path folder) throws IOException {
		if (!Files.isDirectory(folder)) throw new IOException("The server folder does not exist: " + folder);
		Path real = folder.toRealPath();
		try (DirectoryStream<Path> processes = Files.newDirectoryStream(Path.of("/proc"), "[0-9]*")) {
			for (Path other : processes) {
				try {
					if (Files.readSymbolicLink(other.resolve("cwd")).equals(real) && Files.readSymbolicLink(other.resolve("exe")).endsWith("java"))
						throw new Refused("This server is already running somewhere else, such as MCSManager. Stop it there, then start it here.");
				} catch (Refused e) {
					throw e;
				} catch (IOException e) {
					// Another user's, or it ended just now.
				}
			}
		}
		try (DirectoryStream<Path> worlds = Files.newDirectoryStream(real, Files::isDirectory)) {
			for (Path world : worlds) {
				Path lock = world.resolve("session.lock");
				if (!Files.exists(lock)) continue;
				try (var channel = FileChannel.open(lock, StandardOpenOption.WRITE); var held = channel.tryLock()) {
					if (held == null) throw new Refused("Another program is using a world of this server: " + world.getFileName());
				}
			}
		}
	}

	private static void checkFree(Path folder) throws IOException {
		checkUnused(folder);
		InetSocketAddress address = address(folder);
		if (address == null) return;
		try (var socket = new ServerSocket()) {
			socket.bind(address);
		} catch (IOException e) {
			throw new Refused("Another program is using the port of this server: " + address.getPort());
		}
	}

	/** Where the server will listen, or null if its settings do not say. */
	static InetSocketAddress address(Path folder) throws IOException {
		String host = "", port = "";
		if (Files.exists(folder.resolve("server.properties"))) {
			var settings = new Properties();
			try (var in = Files.newInputStream(folder.resolve("server.properties"))) {
				settings.load(in);
			}
			host = settings.getProperty("server-ip", "").strip();
			port = settings.getProperty("server-port", "").strip();
		} else if (Files.exists(folder.resolve("velocity.toml"))) {
			var bind = Pattern.compile("(?m)^\\s*bind\\s*=\\s*\"(.*):(\\d+)\"").matcher(Files.readString(folder.resolve("velocity.toml")));
			if (bind.find()) {
				host = bind.group(1);
				port = bind.group(2);
			}
		}
		if (!port.matches("\\d{1,5}") || Integer.parseInt(port) > 65535) return null;
		return host.isEmpty() ? new InetSocketAddress(Integer.parseInt(port)) : new InetSocketAddress(InetAddress.getByName(host), Integer.parseInt(port));
	}

	/** Both halves of a restart that was asked for: going down and coming up. */
	boolean restarting() { return again && (status == Status.STOPPING || status == Status.STARTING) || want == Want.RESTART; }

	void stop(boolean restart) throws IOException {
		if (!alive()) throw new IOException("The server is off.");
		want(restart ? Want.RESTART : Want.OFF);
		again = restart;
		status = Status.STOPPING;
		send(entry.stop());
	}

	void kill() throws IOException {
		if (!alive()) throw new IOException("The server is off.");
		want(Want.OFF);
		again = false;
		status = Status.STOPPING;
		process.destroyForcibly();
	}

	void send(String line) throws IOException {
		if (!alive()) throw new IOException("The server is off.");
		if (line.isBlank() || line.length() > 1000 || line.chars().anyMatch(Character::isISOControl)) throw new IOException("This command cannot be sent.");
		// "rw" because opening a pipe only for writing waits for a reader.
		try (var out = new RandomAccessFile(pipe.toFile(), "rw")) {
			out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
		}
	}

	/** Once a second. */
	void tick() throws IOException {
		if (process == null) return;
		if (!process.isAlive()) {
			ended();
			return;
		}
		scan();
		thawIfAbandoned();
		if (Files.size(console) > LOG_LIMIT) {
			// shortcut: lines written between the two steps are lost here; the server's own logs folder has them all.
			Files.copy(console, run.resolve("console-previous.log"), StandardCopyOption.REPLACE_EXISTING);
			new RandomAccessFile(console.toFile(), "rw") {{ setLength(0); }}.close();
			scanned = 0;
		}
		long now = System.nanoTime(), used = process.info().totalCpuDuration().map(time -> time.toNanos()).orElse(0L);
		if (cpuAt != 0) cpu = 100.0 * (used - cpuNanos) / (now - cpuAt) / Runtime.getRuntime().availableProcessors();
		cpuNanos = used;
		cpuAt = now;
	}

	/** Learns from the console that the server is ready, or that someone stopped it in the game. */
	private void scan() throws IOException {
		if (!Files.exists(console)) return;
		for (Chunk chunk; !(chunk = read(scanned)).text.isEmpty(); scanned = chunk.next) {
			for (String line : chunk.text.split("\n")) {
				if (status == Status.STARTING && DONE.matcher(line).find()) {
					status = Status.ON;
					again = false;
					write("ready", "");
				} else if (want == Want.ON && STOPPED.matcher(line).find()) {
					want(Want.OFF);
					status = Status.STOPPING;
				}
			}
		}
	}

	private void ended() throws IOException {
		scan();
		process = null;
		status = Status.OFF;
		cpu = 0;
		settle();
		boolean again = want == Want.RESTART;
		if (want == Want.ON) {
			long now = System.currentTimeMillis();
			deaths.removeIf(at -> now - at > DEATHS_WITHIN);
			deaths.add(now);
			boolean restarts = entry.autoRestart() && !busy(); // a deploy decides itself what comes next
			again = restarts && deaths.size() < MAX_DEATHS;
			problem = restarts ? "It stopped " + MAX_DEATHS + " times within 10 minutes, so it was not started again. Look for the cause in the console." : "The server stopped unexpectedly. Look for the cause in the console.";
		}
		this.again = want == Want.RESTART;
		if (!again) {
			want(Want.OFF);
			return;
		}
		String crash = want == Want.RESTART ? null : "It stopped unexpectedly at %tR and was started again. The console from before that is in the logs folder of the server.".formatted(System.currentTimeMillis());
		try {
			launch();
			problem = crash;
		} catch (IOException e) {
			want(Want.OFF);
			process = null;
			status = Status.OFF;
			problem = "Could not start it again. " + e.getMessage();
		}
	}

	long consoleEnd() throws IOException { return Files.size(console); }

	/** When the server last printed something, or 0. */
	long lastOutput() { return console.toFile().lastModified(); }

	/** @param from where the last chunk ended, or -1 for the end of the console */
	Chunk console(long from) throws IOException {
		if (!Files.exists(console)) return new Chunk("", 0, true);
		long size = Files.size(console);
		if (from >= 0 && from <= size) return read(from);
		Chunk end = read(Math.max(0, size - CHUNK));
		// The first line is most likely cut.
		return new Chunk(size > CHUNK ? end.text.substring(end.text.indexOf('\n') + 1) : end.text, end.next, true);
	}

	/** Whole lines only, so no letter is cut in half. */
	private Chunk read(long from) throws IOException {
		byte[] bytes;
		int length;
		try (var in = new RandomAccessFile(console.toFile(), "r")) {
			// Mostly nothing is new, and this is asked many times a second.
			bytes = new byte[(int) Math.clamp(in.length() - from, 0, CHUNK)];
			in.seek(from);
			length = Math.max(0, in.read(bytes));
		}
		int end = length;
		while (end > 0 && bytes[end - 1] != '\n') end--;
		if (end == 0 && length == CHUNK) end = length; // one endless line
		return new Chunk(new String(bytes, 0, end, StandardCharsets.UTF_8), from + end, false);
	}

	/** Tells a process from a later one with the same number. Empty if there is none. */
	private static String identity(long pid) throws IOException {
		try {
			String stat = Files.readString(Path.of("/proc/" + pid + "/stat"));
			// The name in brackets may hold spaces; the start time is the 20th value after it.
			return stat.substring(stat.lastIndexOf(')') + 2).split(" ")[19] + "@" + Files.readString(Path.of("/proc/sys/kernel/random/boot_id")).strip();
		} catch (IOException e) {
			return "";
		}
	}

	private void want(Want next) throws IOException {
		want = next;
		write("want", next.name());
	}

	private void write(String name, String text) throws IOException { Helper.write(run.resolve(name), text); }

	/** Splits like a shell would, but runs nothing. */
	static List<String> words(String command) {
		var words = new ArrayList<String>();
		var word = Pattern.compile("(?:\"[^\"]*\"|'[^']*'|[^\\s\"'])+").matcher(command);
		while (word.find()) words.add(word.group().replaceAll("\"([^\"]*)\"|'([^']*)'", "$1$2"));
		return words;
	}

	/** @param command starts the server; @param stop typed into the console to end it; @param backupHours between two backups, 0 for none; @param backupKeep how many of them */
	record Entry(String id, String name, String folder, String command, String stop, boolean autoRestart, int backupHours, int backupKeep) {
		Entry autoRestart(boolean on) { return new Entry(id, name, folder, command, stop, on, backupHours, backupKeep); }

		Entry command(String next) { return new Entry(id, name, folder, next, stop, autoRestart, backupHours, backupKeep); }

		Entry backups(int hours, int keep) { return new Entry(id, name, folder, command, stop, autoRestart, hours, keep); }
	}

	private static final class Refused extends IOException {
		Refused(String message) { super(message); }
	}
}
