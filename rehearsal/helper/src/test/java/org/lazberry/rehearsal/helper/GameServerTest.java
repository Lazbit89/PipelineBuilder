package org.lazberry.rehearsal.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The parts that do not need Linux. Starting, stopping and crashing are checked against a real server. */
class GameServerTest {
	@Test
	void splitsCommandsWithoutRunningAnything() {
		assertEquals(List.of("java", "-Xmx8G", "-jar", "server.jar", "nogui"), GameServer.words("java -Xmx8G  -jar server.jar nogui"));
		assertEquals(List.of("/opt/my java/bin/java", "-Da=b c", "$(reboot);", "x"), GameServer.words("\"/opt/my java/bin/java\" -Da='b c' $(reboot); x"));
		assertEquals(List.of(), GameServer.words("  "));
	}

	@Test
	void readsWhereAServerListens(@TempDir Path folder) throws Exception {
		assertNull(GameServer.address(folder));
		Files.writeString(folder.resolve("velocity.toml"), "# bind = \"1.1.1.1:1\"\nbind = \"0.0.0.0:25577\"\n");
		assertEquals(25577, GameServer.address(folder).getPort());
		Files.writeString(folder.resolve("server.properties"), "server-ip=127.0.0.1\nserver-port=25570\n");
		assertEquals("/127.0.0.1:25570", GameServer.address(folder).toString());
	}
}
