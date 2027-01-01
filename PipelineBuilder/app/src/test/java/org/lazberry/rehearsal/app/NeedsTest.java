package org.lazberry.rehearsal.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class NeedsTest {
	@TempDir Path folder;

	private Path jar(String kind, String text, int java) throws Exception {
		Path jar = Files.createTempFile(folder, "a", ".jar");
		try (var zip = new ZipOutputStream(Files.newOutputStream(jar))) {
			zip.putNextEntry(new ZipEntry(kind));
			zip.write(text.getBytes());
			zip.putNextEntry(new ZipEntry("a/Main.class"));
			zip.write(new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, (byte) (java + 44)});
		}
		return jar;
	}

	private static Needs.Described on(String text) { return new Needs.Described("x.jar", "plugin.yml", text); }

	@Test
	void findsWhatIsMissing() throws Exception {
		var server = new Needs.Server("1.21.4", 21, List.of(on("name: WorldGuard\nversion: 7\ndepend: [WorldEdit]"), on("name: PlugManX\nversion: 3\nprovides: [PlugMan]")));
		var view = Needs.check(jar("plugin.yml", "name: Shop\nmain: a.Main\nversion: 2\napi-version: '1.21'\ndepend: [WorldGuard, PlugMan, My Eco]\nsoftdepend: [Vault]", 21), server);
		assertEquals(List.of("Shop needs My_Eco, but it is not on this server.", "WorldGuard needs WorldEdit, but it is not on this server."), view.problems());
		assertEquals(List.of("WorldGuard 7", "PlugMan 3"), view.met());
		assertEquals(List.of("Vault"), view.optional());
	}

	@Test
	void readsPaperPlugins() throws Exception {
		var view = Needs.check(jar("paper-plugin.yml", "name: Shop\nmain: a.Main\nversion: 2\ndepend: [Ignored]\ndependencies:\n  bootstrap:\n    Early: {}\n  server:\n    Vault: {required: false}\n    Nexo:\n      load: BEFORE", 21),
				new Needs.Server("1.21.4", 21, List.of()));
		assertEquals(List.of("Shop needs Early, but it is not on this server.", "Shop needs Nexo, but it is not on this server."), view.problems());
		assertEquals(List.of("Vault"), view.optional());
	}

	@Test
	void noticesVersionsAndLostNames() throws Exception {
		var server = new Needs.Server("1.21.4", 21, List.of(on("name: Shop\nversion: 1\nprovides: [OldShop]"), on("name: Addon\nversion: 1\ndepend: [OldShop]")));
		var view = Needs.check(jar("plugin.yml", "name: Shop\nmain: a.Main\nversion: 2\napi-version: 1.21.11", 25), server);
		assertEquals(List.of("Addon needs OldShop, which came with the current version of Shop but not with the new one.", "Shop is made for Minecraft 1.21.11 or newer, but this server runs 1.21.4.",
				"Shop needs Java 25 or newer, but this server runs on Java 21."), view.problems());
		assertFalse(Needs.newer("1.21", "1.21.0"));
		assertTrue(Needs.newer("26.1", "1.21.11"));
		assertFalse(Needs.newer("1.21.11", ""));
	}
}
