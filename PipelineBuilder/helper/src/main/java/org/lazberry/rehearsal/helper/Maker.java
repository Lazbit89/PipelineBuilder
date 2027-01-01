package org.lazberry.rehearsal.helper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/** Puts new servers together: the official jar and the first settings. */
final class Maker {
	/** What the user chose, checked. @param kind one of KINDS; the last three are not for Velocity */
	record Order(String kind, String name, Path folder, String version, int memoryGb, int port, int players, String mode, String world) {
		static Order read(JsonObject from, long totalMemoryMb) throws IOException {
			String kind = Helper.text(from, "kind");
			if (!KINDS.contains(kind)) throw new IOException("Choose a server type.");
			boolean game = !kind.equals("velocity");
			if (game && !Helper.text(from, "eula").equals("true")) throw new IOException("You have to agree to the Minecraft EULA to create a server.");
			String version = Helper.text(from, "version"), mode = Helper.text(from, "mode"), world = Helper.text(from, "world");
			if (!RELEASE.matcher(version).matches()) throw new IOException("Choose a version.");
			if (game && (!Set.of("survival", "creative", "adventure").contains(mode) || !Set.of("normal", "flat").contains(world))) throw new IOException("Choose a game mode and a world.");
			return new Order(kind, Helper.name(from), folder(Helper.text(from, "folder")), version,
					number(from, "memory", "Memory (GB)", 1, (int) Math.max(1, totalMemoryMb >> 10)), number(from, "port", "Port", 1024, 65535),
					game ? number(from, "players", "Max players", 1, 10000) : 0, mode, world);
		}

		boolean proxy() { return kind.equals("velocity"); }

		static int number(JsonObject from, String key, String name, int least, int most) throws IOException {
			String text = Helper.text(from, key);
			if (!text.matches("\\d{1,6}") || Integer.parseInt(text) < least || Integer.parseInt(text) > most)
				throw new IOException(name + " must be between " + least + " and " + most + ".");
			return Integer.parseInt(text);
		}

		/** Never a folder that holds anything. */
		private static Path folder(String text) throws IOException {
			Path folder = Path.of(text.strip());
			if (!folder.isAbsolute()) throw new IOException("Enter the full path of the folder, starting with /.");
			folder = folder.normalize();
			if (Files.exists(folder)) {
				if (!Files.isDirectory(folder)) throw new IOException("There is a file with this name: " + folder);
				try (var files = Files.newDirectoryStream(folder)) {
					if (files.iterator().hasNext()) throw new IOException("This folder is not empty: " + folder);
				}
			}
			Path parent = folder;
			while (!Files.exists(parent)) parent = parent.getParent();
			if (!Files.isWritable(parent)) throw new IOException("No permission to create a folder here: " + parent);
			if (Files.getFileStore(parent).getUsableSpace() < 2L << 30) throw new IOException("Less than 2 GB of disk space is free.");
			return folder;
		}
	}

	static final URI PAPER_MC = URI.create("https://fill.papermc.io/v3/projects/");
	private static final Pattern RELEASE = Pattern.compile("\\d+(\\.\\d+){1,2}");
	static final URI PURPUR_MC = URI.create("https://api.purpurmc.org/v2/purpur/");
	static final List<String> KINDS = List.of("paper", "purpur", "folia", "velocity");
	private final URI paperMc, purpurMc;

	Maker(URI paperMc, URI purpurMc) {
		this.paperMc = paperMc;
		this.purpurMc = purpurMc;
	}

	/** What there is of one kind. @param versions the newest first @param stable the newest one that is not a trial any more, or null */
	record Offer(List<String> versions, String stable) {}

	/** Without the kinds whose site does not answer, unless none does. */
	Map<String, Offer> offers() throws IOException {
		var offers = new ConcurrentHashMap<String, Offer>();
		var failed = new ConcurrentLinkedQueue<IOException>();
		KINDS.parallelStream().forEach(kind -> {
			try {
				offers.put(kind, offer(kind));
			} catch (IOException e) {
				failed.add(e);
			}
		});
		if (offers.isEmpty()) throw failed.peek();
		return offers;
	}

	/** Older game servers do not run on the Java that current versions need. */
	private Offer offer(String kind) throws IOException {
		if (kind.equals("purpur")) {
			var all = ask(purpurMc, "");
			var versions = new ArrayList<String>();
			for (var version : all.getAsJsonArray("versions")) if (listed(version.getAsString(), 20)) versions.addFirst(version.getAsString());
			return new Offer(versions, all.getAsJsonObject("metadata").get("current").getAsString());
		}
		var versions = versions(kind, kind.equals("velocity") ? Integer.MAX_VALUE : 20);
		return new Offer(versions, kind.equals("velocity") ? null : stable(kind, versions));
	}

	/** @param minor of 1.x, the oldest to list */
	private static boolean listed(String version, int minor) {
		String[] parts = version.split("\\.");
		return RELEASE.matcher(version).matches() && (Integer.parseInt(parts[0]) > 1 || Integer.parseInt(parts[1]) >= minor);
	}

	private List<String> versions(String project, int minor) throws IOException {
		var versions = new ArrayList<String>();
		for (var family : ask(paperMc, project).getAsJsonObject("versions").entrySet())
			for (var version : family.getValue().getAsJsonArray()) if (listed(version.getAsString(), minor)) versions.add(version.getAsString());
		return versions;
	}

	private String stable(String project, List<String> versions) throws IOException {
		for (String version : versions)
			if (ask(paperMc, project + "/versions/" + version + "/builds/latest").get("channel").getAsString().equals("STABLE")) return version;
		return null;
	}

	/** Fetches the jar to a file of ours. @return how to call the Java it needs */
	String fetch(Order order, Path jar, IntConsumer percent) throws IOException {
		boolean purpur = order.kind.equals("purpur");
		// Purpur does not say which Java it needs; it is Paper with changes.
		String version = (purpur ? "paper" : order.kind) + "/versions/" + order.version;
		int needs = ask(paperMc, version).getAsJsonObject("version").getAsJsonObject("java").getAsJsonObject("version").get("minimum").getAsInt();
		String java = java(needs, Runtime.version().feature(), Path.of("/usr/lib/jvm"));
		if (java == null) throw new IOException("This version needs Java " + needs + " or newer. Install it on the computer, then try again.");
		URI address;
		String expected;
		if (purpur) {
			var build = ask(purpurMc, order.version + "/latest");
			address = purpurMc.resolve(order.version + "/" + build.get("build").getAsString() + "/download");
			expected = build.get("md5").getAsString(); // the only one they give
		} else {
			var download = ask(paperMc, version + "/builds/latest").getAsJsonObject("downloads").getAsJsonObject("server:default");
			address = URI.create(download.get("url").getAsString());
			expected = download.getAsJsonObject("checksums").get("sha256").getAsString();
		}
		var connection = open(address);
		long size = connection.getContentLengthLong(), done = 0;
		try {
			var hash = MessageDigest.getInstance(purpur ? "MD5" : "SHA-256");
			try (var in = new DigestInputStream(connection.getInputStream(), hash); var out = Files.newOutputStream(jar)) {
				byte[] bytes = new byte[64 << 10];
				for (int length; (length = in.read(bytes)) > 0; percent.accept((int) Math.min(100, 100 * done / Math.max(1, size)))) {
					out.write(bytes, 0, length);
					done += length;
				}
			}
			if (!HexFormat.of().formatHex(hash.digest()).equals(expected))
				throw new IOException("The downloaded file differs from the official one. Try again.");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
		return java;
	}

	/** Makes the folder. Leaves nothing behind when it fails. */
	static void build(Order order, Path jar) throws IOException {
		boolean existed = Files.exists(order.folder);
		Path settings = order.folder.resolve(order.proxy() ? "velocity.toml" : "server.properties"), eula = order.folder.resolve("eula.txt"), server = order.folder.resolve("server.jar");
		try {
			Files.createDirectories(order.folder);
			if (!order.proxy()) {
				var values = new Properties();
				values.putAll(Map.of("server-port", "" + order.port, "max-players", "" + order.players, "gamemode", order.mode, "level-type", "minecraft:" + order.world, "motd", order.name));
				// The game's own default, which it otherwise complains is missing.
				if (order.world.equals("flat")) values.put("generator-settings", "{\"layers\":[{\"block\":\"minecraft:bedrock\",\"height\":1},{\"block\":\"minecraft:dirt\",\"height\":2},{\"block\":\"minecraft:grass_block\",\"height\":1}],\"biome\":\"minecraft:plains\"}");
				try (var out = Files.newOutputStream(settings)) {
					values.store(out, null);
				}
				Files.writeString(eula, "eula=true\n");
			} else {
				// Velocity fills in single values it misses, but not whole sections.
				Files.writeString(settings, """
						config-version = "2.7"
						bind = "0.0.0.0:%d"
						online-mode = true
						player-info-forwarding-mode = "none"
						forwarding-secret-file = "forwarding.secret"

						[servers]
						# lobby = "127.0.0.1:25566"
						try = []

						[forced-hosts]
						""".formatted(order.port));
			}
			Files.move(jar, server);
		} catch (IOException e) {
			for (Path file : List.of(settings, eula, server)) Files.deleteIfExists(file);
			if (!existed) Files.deleteIfExists(order.folder);
			throw e;
		}
	}

	static String command(Order order, String java) {
		return "%1$s -Xms%2$dG -Xmx%2$dG -jar server.jar%3$s".formatted(java, order.memoryGb, order.proxy() ? "" : " nogui");
	}

	/** The oldest Java that is new enough: older servers refuse much newer ones. */
	static String java(int needs, int usual, Path installed) throws IOException {
		String best = usual >= needs ? "java" : null;
		int bestVersion = usual >= needs ? usual : Integer.MAX_VALUE;
		if (Files.isDirectory(installed))
			try (var folders = Files.newDirectoryStream(installed)) {
				for (Path folder : folders) {
					if (!Files.isReadable(folder.resolve("release")) || !Files.exists(folder.resolve("bin/java"))) continue;
					var version = Pattern.compile("JAVA_VERSION=\"(\\d+)").matcher(Files.readString(folder.resolve("release")));
					if (!version.find() || Integer.parseInt(version.group(1)) < needs || Integer.parseInt(version.group(1)) >= bestVersion) continue;
					best = folder.resolve("bin/java").toString();
					bestVersion = Integer.parseInt(version.group(1));
				}
			}
		return best;
	}

	private static JsonObject ask(URI api, String path) throws IOException {
		try (var in = open(api.resolve(path)).getInputStream()) {
			return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
		}
	}

	private static HttpURLConnection open(URI address) throws IOException {
		var connection = (HttpURLConnection) address.toURL().openConnection();
		connection.setRequestProperty("User-Agent", "plugin-rehearsal/1.0");
		connection.setConnectTimeout(8_000);
		connection.setReadTimeout(15_000);
		try {
			if (connection.getResponseCode() == 200) return connection;
		} catch (IOException e) {
			throw new IOException("The computer could not reach " + address.getHost() + ". Check its internet connection.", e);
		}
		throw new IOException(address.getHost() + " does not have the file (" + connection.getResponseCode() + ").");
	}
}
