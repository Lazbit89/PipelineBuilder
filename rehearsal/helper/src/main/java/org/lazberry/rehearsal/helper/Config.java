package org.lazberry.rehearsal.helper;

import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A server's own settings: the memory in its start command, its port, and server.properties. */
final class Config {
	/** @param memoryMb 0 when the start command does not say; @param port 0 when the files do not say; @param values server.properties without the port and passwords */
	record Shown(long memoryMb, int port, Map<String, String> values) {}

	private static final Pattern SECRET = Pattern.compile("password|secret"), MEMORY = Pattern.compile("(?<=^|\\s)-Xm([xs])(\\d+)([kKmMgG]?)(?=\\s|$)"),
			BIND = Pattern.compile("(?m)^(\\s*bind\\s*=\\s*\".*:)\\d+(?=\")");
	private static final Map<String, int[]> LIMITS = Map.of("max-players", new int[] {1, 10000}, "view-distance", new int[] {2, 32}, "simulation-distance", new int[] {2, 32});

	static Shown read(GameServer.Entry entry) throws IOException {
		var values = new TreeMap<String, String>();
		Path file = Path.of(entry.folder(), "server.properties");
		if (Files.exists(file)) load(file).forEach((key, value) -> values.put((String) key, (String) value));
		values.keySet().removeIf(key -> key.equals("server-port") || SECRET.matcher(key).find());
		var address = GameServer.address(Path.of(entry.folder()));
		return new Shown(memory(entry.command(), "x") >> 20, address == null ? 0 : address.getPort(), values);
	}

	/** Checks everything before it writes anything. @param port 0 to leave it */
	static void write(GameServer.Entry entry, int port, JsonObject changes) throws IOException {
		var known = read(entry).values();
		for (var change : changes.entrySet()) {
			String key = change.getKey(), value = Helper.text(changes, key);
			if (!known.containsKey(key)) throw new IOException("server.properties has no such setting: " + key);
			if (value.length() > 5000 || value.chars().anyMatch(Character::isISOControl)) throw new IOException("This value cannot be used: " + key);
			int[] limit = LIMITS.get(key);
			if (limit != null) Maker.Order.number(changes, key, key, limit[0], limit[1]);
			if (Set.of("true", "false").contains(known.get(key)) && !Set.of("true", "false").contains(value)) throw new IOException(key + " can only be true or false.");
		}
		if (port == 0 && changes.isEmpty()) return;
		Path file = Path.of(entry.folder(), "server.properties");
		if (Files.exists(file)) {
			// The server itself rewrites this file in the same way at every start, so nothing is lost that would have stayed.
			var all = load(file);
			for (String key : changes.keySet()) all.setProperty(key, Helper.text(changes, key));
			if (port != 0) all.setProperty("server-port", "" + port);
			var out = new ByteArrayOutputStream();
			all.store(out, "Minecraft server properties");
			replace(file, out.toByteArray());
			return;
		}
		file = Path.of(entry.folder(), "velocity.toml");
		var bind = Files.exists(file) ? BIND.matcher(Files.readString(file)) : null;
		if (bind == null || !bind.find()) throw new IOException("No settings file with a port was found. Start the server once, then change it.");
		replace(file, bind.replaceFirst("$1" + port).getBytes(StandardCharsets.UTF_8));
	}

	/** The start command with another memory limit. The memory taken at the start goes along if it was the same or would be more. */
	static String memory(String command, int gb) throws IOException {
		long most = memory(command, "x"), least = memory(command, "s"), next = (long) gb << 30;
		if (most == 0) throw new IOException("The start command has no -Xmx, so the memory cannot be changed.");
		return MEMORY.matcher(command).replaceAll(found -> Matcher.quoteReplacement(
				found.group(1).equals("x") || least == most || least > next ? "-Xm" + found.group(1) + gb + "G" : found.group()));
	}

	/** In bytes, 0 if it is not there. The last one counts, as in Java. */
	private static long memory(String command, String which) {
		long bytes = 0;
		for (var found = MEMORY.matcher(command); found.find(); )
			if (found.group(1).equals(which)) bytes = Long.parseLong(found.group(2)) << switch (found.group(3).toLowerCase()) { case "g" -> 30; case "m" -> 20; case "k" -> 10; default -> 0; };
		return bytes;
	}

	/** UTF-8 as the game reads it, or else the older Latin-1. */
	private static Properties load(Path file) throws IOException {
		byte[] bytes = Files.readAllBytes(file);
		var charset = StandardCharsets.UTF_8;
		try {
			charset.newDecoder().decode(ByteBuffer.wrap(bytes));
		} catch (CharacterCodingException e) {
			charset = StandardCharsets.ISO_8859_1;
		}
		var values = new Properties();
		try {
			values.load(new InputStreamReader(new ByteArrayInputStream(bytes), charset));
		} catch (IllegalArgumentException e) {
			throw new IOException("Could not read server.properties: " + e.getMessage());
		}
		return values;
	}

	/** All or nothing, with the same permissions as before: the file may hold passwords. */
	private static void replace(Path file, byte[] bytes) throws IOException {
		file = file.toRealPath();
		Path next = file.resolveSibling(file.getFileName() + ".new");
		Files.copy(file, next, StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
		Files.write(next, bytes);
		Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	private Config() {}
}
