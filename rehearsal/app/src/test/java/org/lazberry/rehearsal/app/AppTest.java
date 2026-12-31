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

	private static Session session() { return new Session(REMOTE, new Servers(REMOTE, List.of()), List.of(), Path.of("unused")); }

	@Test
	void followsTheEngine() {
		var session = session();
		for (String line : "· 사전 점검\n· 기존 버전 실행\n· 복제본 정리\n\n판정: 위험\n  - 새 에러\n자세한 결과: /home/a/work/results/20261231-045144-376".split("\n")) session.line(line);
		assertEquals("복제본 정리", session.state().step());
		assertEquals("20261231-045144-376", session.state().result());
		assertNull(session.state().stopped());
	}

	@Test
	void listsPluginsAsTheyStart() {
		var session = session();
		session.line("· 기존 버전 실행");
		session.console("\u001B[32m[04:50:02 INFO]: [WorldEdit] Enabling WorldEdit v7.4.2+7450-eb8e82c\u001B[m");
		session.console("[04:50:15 INFO]: [Citizens] Enabling Citizens v2.0.42-SNAPSHOT (build 4171)");
		for (int i = 0; i < 1000; i++) session.console("[04:50:16 INFO]: line " + i);
		assertEquals(List.of("WorldEdit", "Citizens"), session.state().enabled());
		assertEquals(400, session.state().log().size());
	}

	@Test
	void aRefusalKeepsItsReason() {
		var session = session();
		session.line("중단: 네이티브 코드가 든 플러그인이 있습니다: spark");
		session.line("이 코드가 직접 통신하면 막지 못합니다. 괜찮다면 --allow-native를 붙여 다시 실행하세요.");
		assertTrue(session.state().needsNative());
		assertEquals("네이티브 코드가 든 플러그인이 있습니다: spark\n이 코드가 직접 통신하면 막지 못합니다.", session.state().stopped());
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
		assertThrows(Exception.class, () -> Settings.read(file));
		Files.writeString(file, "{\"ssh\":\"me@host\",\"folder\":\"lab; reboot\"}");
		assertThrows(Exception.class, () -> Settings.read(file));
		new Settings("me@host:2222", "lab").write(file);
		assertEquals("ssh -p 2222 me@host", Settings.read(file).command());
		assertNull(Settings.read(folder.resolve("none.json")));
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
		var web = new Web(session(), new Servers(REMOTE, List.of()), () -> {});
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
