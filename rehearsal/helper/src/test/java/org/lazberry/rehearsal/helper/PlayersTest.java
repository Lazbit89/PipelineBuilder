package org.lazberry.rehearsal.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PlayersTest {
	private static final String STEVE = "11111111-2222-3333-4444-555555555555";

	@Test
	void switchesListsAndOrders(@TempDir Path server) throws Exception {
		Path jar = Files.writeString(server.resolve("tools.jar"), "one"), plugins = server.resolve("plugins"), data = plugins.resolve("ServerTools");
		var players = new Players(server.toString());
		assertFalse(players.on());
		assertThrows(IOException.class, () -> players.turn(true, jar), "a proxy");
		players.turn(false, jar);
		assertFalse(Files.exists(plugins));

		Files.writeString(server.resolve("server.properties"), "");
		players.turn(true, jar);
		assertTrue(players.on());
		Files.writeString(jar, "two");
		players.update(jar);
		assertEquals("two", Files.readString(plugins.resolve("ServerTools.jar")));
		assertEquals(0, players.players().size());

		Path folder = Files.createDirectories(data.resolve("players").resolve(STEVE));
		Files.writeString(folder.resolve("name"), "Steve");
		String old = "1700000000000-auto.json.gz", dying = "1700000600000-death.json.gz";
		for (String name : new String[]{old, dying})
			try (var out = new GZIPOutputStream(Files.newOutputStream(folder.resolve(name)))) {
				out.write("{\"level\":3,\"inventory\":[null],\"ender\":[],\"shownInventory\":[]}".getBytes());
			}
		Files.writeString(folder.resolve("1700000700000-auto.json.gz.part"), "half");
		assertEquals("death", players.saves(STEVE).getFirst().cause());
		assertEquals(2, players.saves(STEVE).size());
		assertFalse(players.save(STEVE, old).has("inventory"));
		assertThrows(IOException.class, () -> players.saves("../.."));
		assertThrows(IOException.class, () -> players.save(STEVE, "../name"));

		assertThrows(IOException.class, () -> players.restore(STEVE, old, "MONEY"), "nothing saved");
		players.restore(STEVE, old, "ITEMS");
		assertEquals(old, players.players().getFirst().waiting().get("save").getAsString());
		players.cancel(STEVE);
		assertThrows(IOException.class, () -> players.cancel(STEVE));

		players.turn(false, jar);
		assertThrows(IOException.class, () -> players.restore(STEVE, old, "ITEMS"));
		assertEquals(1, players.players().size(), "the saves stay");
		Files.writeString(plugins.resolve("MySQLPlayerDataBridge-4.jar"), "");
		assertThrows(IOException.class, () -> players.turn(true, jar));
	}
}
