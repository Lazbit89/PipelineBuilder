package org.lazberry.rehearsal.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ToolsTest {
	@Test
	void switches(@TempDir Path server) throws Exception {
		Path jar = Files.writeString(server.resolve("tools.jar"), "one"), plugins = server.resolve("plugins");
		var tools = new Tools(server.toString());
		assertFalse(tools.on());
		assertThrows(IOException.class, () -> tools.turn(true, jar), "a proxy");
		tools.turn(false, jar);
		assertFalse(Files.exists(plugins));

		Files.writeString(server.resolve("server.properties"), "");
		tools.turn(true, jar);
		assertTrue(tools.on());
		Files.writeString(jar, "two");
		tools.update(jar);
		assertEquals("two", Files.readString(plugins.resolve("ServerTools.jar")));

		tools.turn(false, jar);
		assertFalse(tools.on());
		assertTrue(Files.exists(plugins.resolve("ServerTools.jar")));
		Files.writeString(plugins.resolve("MySQLPlayerDataBridge-4.jar"), "");
		assertThrows(IOException.class, () -> tools.turn(true, jar));
	}
}
