package org.lazberry.rehearsal.app;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AppTest {
	private static final Remote REMOTE = new Remote(new Settings("nobody@localhost", "lab"));

	private static Computers computers() {
		try {
			return new Computers(Path.of("no such folder", "server.json"));
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private static Session session() { return new Session(REMOTE, new Servers(REMOTE, List.of()), List.of(), computers()); }

	@Test
	void followsTheEngine() {
		var session = session();
		for (String line : "· Safety check\n· Run old version\n· Clean up\n\nVerdict: Danger\n  - New error\nDetails: /home/a/work/results/20261231-045144-376".split("\n")) session.line(line);
		assertEquals("Clean up", session.state().step());
		assertEquals("20261231-045144-376", session.state().result());
		assertNull(session.state().stopped());
	}

	@Test
	void listsPluginsAsTheyStart() {
		var session = session();
		session.line("· Run old version");
		session.console("\u001B[32m[04:50:02 INFO]: [WorldEdit] Enabling WorldEdit v7.4.2+7450-eb8e82c\u001B[m");
		session.console("[04:50:15 INFO]: [Citizens] Enabling Citizens v2.0.42-SNAPSHOT (build 4171)");
		for (int i = 0; i < 1000; i++) session.console("[04:50:16 INFO]: line " + i);
		assertEquals(List.of("WorldEdit", "Citizens"), session.state().enabled());
		assertEquals(400, session.state().log().size());
	}

	@Test
	void aRefusalKeepsItsReason() {
		var session = session();
		session.line("Stopped: Some plugins contain native code: spark");
		session.line("If that code connects on its own, it cannot be blocked. If that is fine, run again with --allow-native.");
		assertTrue(session.state().needsNative());
		assertEquals("Some plugins contain native code: spark\nIf that code connects on its own, it cannot be blocked.", session.state().stopped());
	}

	@Test
	void namesCannotCarryCommands() {
		assertEquals("a__rm_-rf___.jar", Session.safe("a; rm -rf ~ .jar"));
		assertEquals("__etc_x.jar", Session.safe("../etc/x"));
		assertThrows(Exception.class, () -> session().result("../../config"));
	}

	@Test
	void settingsCannotCarryOptions(@TempDir Path folder) throws Exception {
		Path file = folder.resolve("server.json");
		Files.writeString(file, "{\"name\":\"a\",\"ssh\":\"-oProxyCommand=calc\",\"folder\":\"lab\"}");
		assertThrows(Exception.class, () -> new Computers(file));
		Files.writeString(file, "{\"ssh\":\"me@host\",\"folder\":\"lab; reboot\"}");
		assertThrows(Exception.class, () -> new Computers(file));
	}

	@Test
	void remembersComputersAndLanguage(@TempDir Path folder) throws Exception {
		Path file = folder.resolve("server.json");
		assertNull(new Computers(file).current());
		Files.writeString(file, "{\"ssh\":\"me@host:2222\",\"folder\":\"lab\"}"); // from when there was only one
		var computers = new Computers(file);
		assertEquals("ssh -p 2222 me@host", computers.current().command());
		assertEquals("en", computers.language());
		computers.use(new Settings("Second", "me@other", "rehearsal", "\"C:\\my keys\\id\""));
		computers.rename("me@host:2222", "First");
		assertNull(computers.motion());
		computers.move(false);
		computers.speak("ko");
		assertThrows(Exception.class, () -> computers.speak("xx"));
		computers.mute("ef81-1", "ERROR Shop: 잔액이 부족합니다.", true);
		computers.mute("ef81-1", "WARN Shop: x", true);
		computers.mute("ef81-1", "WARN Shop: x", false);
		var again = new Computers(file);
		assertEquals("{\"ef81-1\":[\"ERROR Shop: 잔액이 부족합니다.\"]}", again.muted());
		assertEquals(List.of("First", "Second"), again.all().stream().map(Settings::name).toList());
		assertEquals("lab", again.find("me@host:2222").folder());
		assertEquals("me@other", again.current().ssh());
		assertEquals("ssh -i \"C:\\my keys\\id\" me@other", again.current().command());
		assertEquals("ko", again.language());
		assertEquals(false, again.motion());
		again.remove("me@other");
		assertNull(new Computers(file).current());
		assertEquals(1, new Computers(file).all().size());
	}

	@Test
	void everyPhraseKeepsItsBlanks() throws Exception {
		try (var in = Web.class.getResourceAsStream("/ko.tsv")) {
			for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().filter(l -> !l.isEmpty()).toList()) {
				String[] pair = line.split("\t");
				assertEquals(2, pair.length, line);
				assertEquals(pair[0].split("\\{#?}", -1).length, pair[1].split("\\{#?}", -1).length, line);
			}
		}
	}

	@Test
	void saysWhatTheServersComputerLacks() {
		String tools = "/usr/bin/setsid\n/usr/bin/mkfifo\n/usr/bin/bash\n";
		assertEquals("NOTHING", Connect.judge("Linux\nopenjdk version \"25.0.5.1\" 2026-11-17\n" + tools + "made\n").need());
		assertTrue(Connect.judge("Linux\nopenjdk version \"17.0.1\"\n" + tools + "made\n").command().contains("openjdk-21"));
		assertTrue(Connect.judge("Linux\nbash: java: command not found\n" + tools + "made\n").command().contains("openjdk-21"));
		assertEquals("FAILED", Connect.judge("Darwin\n").need());
	}

	@Test
	void onlyTheWindowGetsIn() throws Exception {
		var servers = new Servers(REMOTE, List.of());
		var web = new Web(session(), servers, new Transfers(REMOTE, servers), computers(), new Builds(computers(), Path.of("none")), new Workshop(computers()), null, () -> {});
		try (var client = HttpClient.newHttpClient()) {
			String[] address = web.address().split("#");
			var request = HttpRequest.newBuilder(URI.create(address[0] + "state"));
			assertEquals(403, client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode());
			assertEquals(200, client.send(request.header("X-Token", address[1]).build(), HttpResponse.BodyHandlers.discarding()).statusCode());
		} finally {
			web.stop();
		}
	}
}
