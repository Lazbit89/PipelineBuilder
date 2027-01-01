package org.lazberry.rehearsal.helper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.*;

class MakerTest {
	@TempDir Path folder;

	private JsonObject request(Path at) {
		var request = JsonParser.parseString("""
				{"kind":"paper","name":"새 서버","version":"1.21.11","memory":"2","port":25570,"players":"30","mode":"creative","world":"flat","eula":true}""").getAsJsonObject();
		request.addProperty("folder", at.toString());
		return request;
	}

	private String refused(String key, String value) {
		var request = request(folder.resolve("new"));
		request.addProperty(key, value);
		return assertThrows(IOException.class, () -> Maker.Order.read(request, 4096)).getMessage();
	}

	@Test
	void refusesWhatWouldNotWork() throws Exception {
		assertTrue(refused("eula", "false").contains("EULA"));
		assertTrue(refused("memory", "5").contains("Memory"));
		assertTrue(refused("port", "80").contains("Port"));
		assertTrue(refused("version", "1.21/../x").contains("version"));
		assertTrue(refused("folder", "servers/x").contains("full path"));
		Files.writeString(folder.resolve("mine.txt"), "x");
		assertTrue(refused("folder", folder.toString()).contains("not empty"));
	}

	@Test
	void fetchesAndBuilds() throws Exception {
		byte[] jar = "not really a jar".getBytes();
		var hash = new String[] {HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar)), HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(jar))};
		var web = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		var api = URI.create("http://127.0.0.1:" + web.getAddress().getPort() + "/projects/");
		web.createContext("/", exchange -> {
			byte[] body = switch (exchange.getRequestURI().getPath()) {
				case "/projects/paper" -> "{\"versions\":{\"26.4\":[\"26.4.1\",\"26.4-rc-1\"],\"1.21\":[\"1.21.11\"],\"1.19\":[\"1.19.4\"]}}".getBytes();
				case "/projects/velocity" -> "{\"versions\":{\"4\":[\"4.4.2\",\"4.4.2-SNAPSHOT\"],\"1.1.0\":[\"1.1.9\"]}}".getBytes();
				case "/projects/paper/versions/1.21.11" -> "{\"version\":{\"java\":{\"version\":{\"minimum\":21}}}}".getBytes();
				case "/projects/paper/versions/26.4.1/builds/latest" -> "{\"channel\":\"BETA\"}".getBytes();
				case "/projects/paper/versions/1.21.11/builds/latest" -> ("{\"channel\":\"STABLE\",\"downloads\":{\"server:default\":{\"size\":" + jar.length + ",\"url\":\"" + api.resolve("/jar") + "\",\"checksums\":{\"sha256\":\"" + hash[0] + "\"}}}}").getBytes();
				case "/purpur/" -> "{\"metadata\":{\"current\":\"1.21.11\"},\"versions\":[\"1.19.4\",\"1.21.11\",\"26.4.1\"]}".getBytes();
				case "/purpur/1.21.11/latest" -> ("{\"build\":\"2568\",\"md5\":\"" + hash[1] + "\"}").getBytes();
				case "/jar", "/purpur/1.21.11/2568/download" -> jar;
				default -> null; // Folia's site is down
			};
			exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
			if (body != null) exchange.getResponseBody().write(body);
			exchange.close();
		});
		web.start();
		try {
			var maker = new Maker(api, api.resolve("/purpur/"));
			var offers = maker.offers();
			var game = new Maker.Offer(List.of("26.4.1", "1.21.11"), "1.21.11");
			assertEquals(Map.of("paper", game, "purpur", game, "velocity", new Maker.Offer(List.of("4.4.2"), null)), offers);

			var order = Maker.Order.read(request(folder.resolve("a/new")), 4096);
			Path file = folder.resolve("download");
			assertTrue(Maker.command(order, maker.fetch(order, file, percent -> {})).endsWith("java -Xms2G -Xmx2G -jar server.jar nogui"));
			Maker.build(order, file);
			assertArrayEquals(jar, Files.readAllBytes(order.folder().resolve("server.jar")));
			assertEquals(25570, GameServer.address(order.folder()).getPort());

			var helper = new Helper(Files.createDirectories(folder.resolve("helper")), maker);
			var create = request(folder.resolve("whole"));
			create.addProperty("op", "create");
			create.addProperty("autoRestart", true);
			var made = make(helper, create);
			assertNull(made.making().problem());
			assertEquals(made.making().id(), made.servers().getFirst().id());
			assertTrue(made.servers().getFirst().autoRestart());
			create.addProperty("folder", folder.resolve("whole/inside").toString());
			assertTrue(assertThrows(IOException.class, () -> helper.answer(create)).getMessage().contains("folder of another server"));
			create.addProperty("folder", folder.resolve("second").toString());
			assertTrue(assertThrows(IOException.class, () -> helper.answer(create)).getMessage().contains("already uses this port"));

			var purpur = request(folder.resolve("purpur"));
			purpur.addProperty("kind", "purpur");
			purpur.addProperty("op", "create");
			purpur.addProperty("port", 25572);
			assertNull(make(helper, purpur).making().problem());
			assertArrayEquals(jar, Files.readAllBytes(folder.resolve("purpur/server.jar")));
			hash[1] = "0".repeat(32);
			purpur.addProperty("port", 25573);
			purpur.addProperty("folder", folder.resolve("purpur2").toString());
			assertTrue(make(helper, purpur).making().problem().contains("differs"));

			hash[0] = "0".repeat(64);
			create.addProperty("port", 25571);
			assertTrue(make(helper, create).making().problem().contains("differs"));
			assertFalse(Files.exists(folder.resolve("second")));
			assertFalse(Files.exists(folder.resolve("helper/new-server.jar")));
			assertTrue(assertThrows(IOException.class, () -> maker.fetch(order, file, percent -> {})).getMessage().contains("differs"));
		} finally {
			web.stop(0);
		}
		var other = Maker.Order.read(request(folder.resolve("b")), 4096);
		assertThrows(IOException.class, () -> Maker.build(other, folder.resolve("missing.jar")));
		assertFalse(Files.exists(other.folder()));
	}

	private static Helper.State make(Helper helper, JsonObject create) throws Exception {
		helper.answer(create);
		var ask = JsonParser.parseString("{\"op\":\"state\"}").getAsJsonObject();
		for (int i = 0; i < 100; i++) {
			var state = (Helper.State) helper.answer(ask);
			if (state.making().id() != null || state.making().problem() != null) return state;
			Thread.sleep(50);
		}
		return fail("not finished");
	}

	@Test
	void knowsWhereOurPluginsRun() throws Exception {
		assertNull(problemOn("1.21.11/paper-1.21.11.jar"));
		assertNull(problemOn("1.21.11/purpur-1.21.11.jar"));
		assertNull(problemOn("no such thing"));
		assertTrue(problemOn("1.21.11/folia-1.21.11.jar").contains("Folia"));
		assertTrue(problemOn("1.21.11/spigot-1.21.11-R0.1-SNAPSHOT.jar").contains("based on"));
		assertTrue(problemOn("1.21.11/server-1.21.11.jar").contains("based on"));
	}

	private String problemOn(String software) throws Exception {
		try (var out = new JarOutputStream(Files.newOutputStream(folder.resolve("server.jar")))) {
			out.putNextEntry(new ZipEntry("META-INF/versions.list"));
			out.write(("0abc\t1.21.11\t" + software + "\n").getBytes());
		}
		return Helper.notLikePaper(new GameServer.Entry("1", "x", folder.toString(), "java -Xmx1G -jar server.jar nogui", "stop", false, 0, 0));
	}

	@Test
	void picksTheOldestJavaThatWillDo() throws Exception {
		for (int version : new int[] {17, 21, 25}) {
			Path bin = Files.createDirectories(folder.resolve("jdk" + version + "/bin"));
			Files.createFile(bin.resolve("java"));
			Files.writeString(folder.resolve("jdk" + version + "/release"), "JAVA_VERSION=\"" + version + ".0.1\"\n");
		}
		assertEquals("java", Maker.java(22, 25, folder));
		assertEquals("java", Maker.java(21, 21, folder));
		assertEquals(folder.resolve("jdk21/bin/java").toString(), Maker.java(21, 25, folder));
		assertEquals(folder.resolve("jdk21/bin/java").toString(), Maker.java(18, 17, folder));
		assertNull(Maker.java(30, 25, folder));
	}
}
