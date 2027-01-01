package org.lazberry.rehearsal.helper;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigTest {
	@TempDir Path folder;

	private GameServer.Entry entry() { return new GameServer.Entry("id", "서버", folder.toString(), "java -Xms2G -Xmx4G -jar server.jar nogui", "stop", false, 0, 0); }

	private void write(int port, String changes) throws IOException { Config.write(entry(), port, JsonParser.parseString(changes).getAsJsonObject()); }

	@Test
	void changesOnlyWhatWasAsked() throws Exception {
		Path file = folder.resolve("server.properties");
		Files.writeString(file, "motd=한글 서버\nserver-port=25565\nmax-players=20\nwhite-list=false\nrcon.password=hidden\nlevel-type=minecraft\\:flat\n");
		var shown = Config.read(entry());
		assertEquals(4096, shown.memoryMb());
		assertEquals(25565, shown.port());
		assertEquals("한글 서버", shown.values().get("motd"));
		assertFalse(shown.values().containsKey("rcon.password"));

		write(25570, "{\"motd\":\"새 이름: a=b\",\"white-list\":\"true\"}");
		shown = Config.read(entry());
		assertEquals(25570, shown.port());
		assertEquals("새 이름: a=b", shown.values().get("motd"));
		assertEquals("true", shown.values().get("white-list"));
		assertEquals("20", shown.values().get("max-players"));
		assertEquals("minecraft:flat", shown.values().get("level-type"));
		assertTrue(Files.readString(file).contains("rcon.password=hidden"));

		String before = Files.readString(file);
		for (String bad : new String[] {"{\"max-players\":\"0\"}", "{\"white-list\":\"yes\"}", "{\"rcon.password\":\"x\"}", "{\"nothing\":\"x\"}", "{\"motd\":\"a\\nb\"}"})
			assertThrows(IOException.class, () -> write(25571, bad), bad);
		assertEquals(before, Files.readString(file));
	}

	@Test
	void changesThePortOfVelocity() throws Exception {
		Files.writeString(folder.resolve("velocity.toml"), "# mine\nbind = \"0.0.0.0:25565\"\n[servers]\nlobby = \"127.0.0.1:25566\"\n");
		write(25580, "{}");
		assertEquals("# mine\nbind = \"0.0.0.0:25580\"\n[servers]\nlobby = \"127.0.0.1:25566\"\n", Files.readString(folder.resolve("velocity.toml")));
	}

	@Test
	void changesTheMemory() throws Exception {
		assertEquals("java -Xms6G -Xmx6G -jar a.jar", Config.memory("java -Xms4G -Xmx4096M -jar a.jar", 6));
		assertEquals("java -Xms1G -Xmx6G -jar a.jar", Config.memory("java -Xms1G -Xmx4G -jar a.jar", 6));
		assertEquals("java -Xms2G -Xmx2G -jar a.jar", Config.memory("java -Xms3G -Xmx4G -jar a.jar", 2));
		assertThrows(IOException.class, () -> Config.memory("./start.sh", 2));
	}
}
