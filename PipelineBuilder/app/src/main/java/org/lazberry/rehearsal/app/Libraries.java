package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** What plugins are often built with, and the newest versions, asked from where they are published. */
final class Libraries {
	/**
	 * @param repository null for Maven Central
	 * @param plugin the plugin that has to be on the server, or null when the library goes into the JAR
	 * @param inside the package that gets a name of its own in the JAR, or null
	 * @param alone without what it is built with itself, because the server has it or nobody needs it
	 */
	record Library(String id, String name, String what, String at, String repository, String plugin, String inside, boolean alone) {}

	/** @param api what Gradle asks for; @param java the oldest that runs it */
	record Minecraft(String version, String api, int java, boolean trial) {}

	static final String PAPER = "https://repo.papermc.io/repository/maven-public/";
	static final List<Library> ALL = List.of(
			new Library("vault", "Vault", "Money and ranks, whichever plugin keeps them", "com.github.MilkBowl:VaultAPI", "https://jitpack.io", "Vault", null, true),
			new Library("placeholderapi", "PlaceholderAPI", "Values like %player_name% in texts", "me.clip:placeholderapi", "https://repo.extendedclip.com/releases/", "PlaceholderAPI", null, true),
			new Library("luckperms", "LuckPerms", "Reads and changes ranks and permissions", "net.luckperms:api", null, "LuckPerms", null, false),
			new Library("packetevents", "PacketEvents", "Sees and sends packets", "com.github.retrooper:packetevents-spigot", "https://repo.codemc.io/repository/maven-releases/", "packetevents", null, false),
			new Library("protocollib", "ProtocolLib", "Sees and sends packets", "net.dmulloy2:ProtocolLib", null, "ProtocolLib", null, true),
			new Library("worldedit", "WorldEdit", "Changes many blocks at once. Also fits FastAsyncWorldEdit", "com.sk89q.worldedit:worldedit-bukkit", "https://maven.enginehub.org/repo/", "WorldEdit", null, false),
			new Library("worldguard", "WorldGuard", "Protected regions and their flags", "com.sk89q.worldguard:worldguard-bukkit", "https://maven.enginehub.org/repo/", "WorldGuard", null, false),
			new Library("citizens", "Citizens", "NPCs", "net.citizensnpcs:citizens-main", "https://maven.citizensnpcs.co/repo", "Citizens", null, true),
			new Library("mythicmobs", "MythicMobs", "Custom mobs and their skills", "io.lumine:Mythic-Dist", "https://mvn.lumine.io/repository/maven-public/", "MythicMobs", null, true),
			new Library("nexo", "Nexo", "Custom items, blocks and furniture", "com.nexomc:nexo", "https://repo.nexomc.com/releases", "Nexo", null, true),
			new Library("oraxen", "Oraxen", "Custom items, blocks and furniture", "io.th0rgal:oraxen", "https://repo.oraxen.com/releases", "Oraxen", null, true),
			new Library("hikari", "HikariCP", "Keeps database connections ready. The MySQL and SQLite drivers are in the server already", "com.zaxxer:HikariCP", null, null, "com.zaxxer.hikari", true),
			new Library("jedis", "Jedis", "Talks to Redis", "redis.clients:jedis", null, null, "redis.clients", false),
			new Library("caffeine", "Caffeine", "Keeps values in memory for a while", "com.github.ben-manes.caffeine:caffeine", null, null, "com.github.benmanes.caffeine", true),
			new Library("lombok", "Lombok", "Writes getters and constructors for you", "org.projectlombok:lombok", null, null, null, true));
	static final Library SHADOW = new Library("shadow", "Shadow", "", "com.gradleup.shadow:com.gradleup.shadow.gradle.plugin", "https://plugins.gradle.org/m2/", null, null, true);

	private static final Pattern VERSION = Pattern.compile("<version>([^<]+)</version>"), JVM = Pattern.compile("\"org\\.gradle\\.jvm\\.version\"\\s*:\\s*(\\d+)");

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
	private final Map<String, String> answers = new ConcurrentHashMap<>();

	static Library get(String id) throws IOException {
		return ALL.stream().filter(one -> one.id.equals(id)).findFirst().orElseThrow(() -> new IOException("There is no such record."));
	}

	/** The newest finished version that a project with this Java can use. */
	String newest(Library library, int java) throws IOException {
		String repository = library.repository == null ? "https://repo1.maven.org/maven2/" : library.repository, artifact = library.at.split(":")[1];
		String base = repository + (repository.endsWith("/") ? "" : "/") + library.at.split(":")[0].replace('.', '/') + "/" + artifact + "/";
		String list = ask(base + "maven-metadata.xml");
		if (list == null) throw new IOException("No version of " + library.name + " was found at " + URI.create(base).getHost() + ".");
		var all = VERSION.matcher(list).results().map(found -> found.group(1)).toList();
		var finished = all.stream().filter(version -> version.matches("v?\\d+(\\.\\d+)*")).sorted(Comparator.comparing(Libraries::numbers, Arrays::compare)).toList();
		if (finished.isEmpty()) {
			if (all.isEmpty()) throw new IOException("No version of " + library.name + " was found at " + URI.create(base).getHost() + ".");
			return all.getLast(); // some only publish builds in progress
		}
		for (String version : finished.reversed().subList(0, Math.min(25, finished.size()))) {
			String about = ask(base + version + "/" + artifact + "-" + version + ".module");
			var needs = JVM.matcher(about == null ? "" : about);
			if (!needs.find() || Integer.parseInt(needs.group(1)) <= java) return version;
		}
		throw new IOException("No version of " + library.name + " runs on Java " + java + ".");
	}

	/** The newest first. */
	List<Minecraft> minecraft() throws IOException {
		String list = ask(PAPER + "io/papermc/paper/paper-api/maven-metadata.xml");
		if (list == null) throw new IOException("No version of Paper was found.");
		var found = new LinkedHashMap<String, Minecraft>();
		for (var each : VERSION.matcher(list).results().toList()) {
			String api = each.group(1), version = api.replaceFirst("(-R0\\.1-SNAPSHOT|\\.build\\..*)$", "");
			if (!version.matches("\\d+(\\.\\d+)+") || version.equals(api) || Arrays.compare(numbers(version), numbers("1.20")) < 0) continue;
			found.put(version, new Minecraft(version, api, java(version), api.contains(".build.") && !api.endsWith("-stable"))); // of its builds the last
		}
		var all = new ArrayList<>(found.values());
		all.sort(Comparator.comparing((Minecraft one) -> numbers(one.version), Arrays::compare).reversed());
		return all;
	}

	static int java(String minecraft) {
		return Arrays.compare(numbers(minecraft), numbers("26")) >= 0 ? 25 : Arrays.compare(numbers(minecraft), numbers("1.20.5")) >= 0 ? 21 : 17;
	}

	private static int[] numbers(String version) { return Arrays.stream(version.replace("v", "").split("\\.")).mapToInt(Integer::parseInt).toArray(); }

	/** Asked once while the app is open. @return null when there is no such file */
	private String ask(String address) throws IOException {
		String known = answers.get(address);
		if (known != null) return known.isEmpty() ? null : known;
		try {
			var answer = http.send(HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(15)).header("User-Agent", "plugin-tool/1.0").build(), HttpResponse.BodyHandlers.ofString());
			if (answer.statusCode() != 200 && answer.statusCode() != 404) throw new IOException(URI.create(address).getHost() + " answered with error " + answer.statusCode() + ".");
			String text = answer.statusCode() == 404 ? "" : answer.body();
			answers.put(address, text);
			return text.isEmpty() ? null : text;
		} catch (InterruptedException e) {
			throw new IOException(e);
		} catch (java.net.ConnectException | java.net.http.HttpTimeoutException e) {
			throw new IOException("Could not reach " + URI.create(address).getHost() + ". Check the internet connection.", e);
		}
	}
}
