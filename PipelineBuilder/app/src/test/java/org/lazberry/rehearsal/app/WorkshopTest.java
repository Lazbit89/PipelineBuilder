package org.lazberry.rehearsal.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopTest {
	private static final Libraries.Minecraft MINECRAFT = new Libraries.Minecraft("1.21.11", "1.21.11-R0.1-SNAPSHOT", 21, false);

	@TempDir
	private Path folder;

	@Test
	void findsBlocksPastTextAndComments() {
		String gradle = "// dependencies {\nbuildscript { dependencies { a } }\nval x = \"dependencies { ${y} }\"\ndependencies {\n\timplementation(\"b:{\") // }\n}\n";
		assertEquals("\n\timplementation(\"b:{\") // }\n", part(gradle, Edit.block(gradle, "dependencies")));
		assertEquals("\n\n\timplementation(\"b:{\") // }\n\tc\n".substring(1), part(Edit.last(gradle, Edit.block(gradle, "dependencies"), "c"), Edit.block(Edit.last(gradle, Edit.block(gradle, "dependencies"), "c"), "dependencies")));
		assertNull(Edit.block(gradle, "repositories"));
	}

	private static String part(String text, int[] block) { return text.substring(block[0], block[1]); }

	@Test
	void addsToBlocksOfEveryShape() {
		assertEquals("a { b\n    c\n}", last("a { b }"));
		assertEquals("a {\n    c\n}", last("a {}"));
		assertEquals("x {\r\n\ta {\r\n\t\tb\r\n\t\tc\r\n\t}\r\n}", Edit.last("x {\r\n\ta {\r\n\t\tb\r\n\t}\r\n}", Edit.anywhere("x {\r\n\ta {\r\n\t\tb\r\n\t}\r\n}", "a"), "c"));
		assertEquals("void on() {\n\tc;\n\tb;\n}", Edit.first("void on() {\n\tb;\n}", Edit.method("void on() {\n\tb;\n}", "on"), "c;"));
		assertEquals("void on() {\n    c;\n    b; }", Edit.first("void on() { b; }", Edit.method("void on() { b; }", "on"), "c;"));
		assertNull(Edit.method("x.on(); { }", "on"));
	}

	private static String last(String text) { return Edit.last(text, Edit.block(text, "a"), "c"); }

	@Test
	void editsLists() {
		assertEquals("name: A\ndepend: [X]\n", Edit.list("name: A\n", "depend", "X"));
		assertEquals("depend: [A, X] # why\nb: 1\n", Edit.list("depend: [A] # why\nb: 1\n", "depend", "X"));
		assertEquals("depend: [X]\n", Edit.list("depend: []\n", "depend", "X"));
		assertEquals("depend: [A, X]\r\nb: 1\r\n", Edit.list("depend: A\r\nb: 1\r\n", "depend", "X"));
		assertEquals("depend:\n  - A\n  - B\n  - X\nb: 1\n", Edit.list("depend:\n  - A\n  - B\nb: 1\n", "depend", "X"));
		assertEquals("softdepend: [B]\ndepend: [X]\n", Edit.list("softdepend: [B]\n", "depend", "X"));
		assertEquals("b: 1\n", Edit.unlist("depend: [X]\nb: 1\n", "depend", "X"));
		assertEquals("depend: [A, B]\nb: 1\n", Edit.unlist("depend: [A, 'X', B]\nb: 1\n", "depend", "X"));
		assertEquals("depend:\n- A\nb: 1\n", Edit.unlist("depend:\n- A\n- X\nb: 1\n", "depend", "X"));
		assertEquals("b: 1\n", Edit.unlist("depend:\n- X\nb: 1\n", "depend", "X"));
		assertEquals("commands:\n    new:\n        usage: x\n    old:\n        usage: y\n", Edit.entry("commands:\n    old:\n        usage: y\n", "commands", "new", "usage: x"));
		assertEquals("a: 1\ncommands:\n  new:\n    usage: x\n", Edit.entry("a: 1\n", "commands", "new", "usage: x"));
	}

	@Test
	void showsWhatChanges() {
		var lines = Sheet.difference("a\nb\nc\nd\ne\nf\ng\nh\n", "a\nb\nc\nd\ne\nX\nf\nh\n");
		assertEquals("…0 c3 d4 e5 +X6 f7 -g7 h8", lines.stream().map(line -> (line.mark() == ' ' ? "" : String.valueOf(line.mark())) + line.text() + line.number()).collect(Collectors.joining(" ")));
	}

	private static Starter.Order order(String style, Code.Piece... pieces) { return new Starter.Order("Homes", "com.example.homes", "", "1.21.11", style, List.of(pieces), List.of()); }

	@Test
	void startsAProjectWithItsCodeRegistered() throws IOException {
		var sheet = Starter.plan(order("paper", new Code.Piece("command", "HomeCommand", "집"), new Code.Piece("listener", "Joins", "join"), new Code.Piece("task", "Saver", "60"), new Code.Piece("config", "Settings", "")), MINECRAFT, null, null);
		String main = sheet.read("src/main/java/com/example/homes/HomesPlugin.java");
		assertTrue(main.contains("""
					public void onEnable() {
						saveDefaultConfig();
						getServer().getPluginCommand("집").setExecutor(new HomeCommand());
						getServer().getPluginManager().registerEvents(new Joins(), this);
						getServer().getScheduler().runTaskTimer(this, new Saver(), 20L, 20L * 60);
						getLogger().info(Settings.read(getConfig()).greeting());
					}
				""".indent(0).replaceFirst("^", "").stripTrailing()), main);
		assertTrue(sheet.read("src/main/resources/plugin.yml").contains("commands:\n  집:\n"));
		assertTrue(sheet.read("src/main/java/com/example/homes/Joins.java").contains("public void onJoin(PlayerJoinEvent event)"));

		Path made = folder.resolve("Homes");
		Starter.make(made, sheet);
		assertTrue(Files.size(made.resolve("gradle/wrapper/gradle-wrapper.jar")) > 10_000);
		assertEquals(1, Workshop.modules(made).size());
		assertThrows(IOException.class, () -> Starter.make(made, sheet)); // never over something
		try (var left = Files.list(folder)) { assertEquals(1, left.count()); }
	}

	@Test
	void addsCodeToAnLrfProjectWithoutTouchingItsMainClass() throws IOException {
		String main = "package a.b;\n\nimport org.lazberry.lrf.LazberryRegistryFramework;\n\npublic final class Homes extends LazberryRegistryFramework {\n}\n";
		var sheet = new Sheet(null);
		sheet.write("Homes.java", main);
		sheet.write("res/plugin.yml", "name: Homes\n");
		var spot = new Code.Spot("src", "res", "plugin.yml", "a.b", "Homes.java", Starter.LRF, Starter.PLUGIN);
		for (var piece : List.of(new Code.Piece("command", "HomeCommand", "home"), new Code.Piece("listener", "Joins", "join"), new Code.Piece("task", "Saver", "60"), new Code.Piece("config", "Settings", ""))) Code.add(sheet, spot, piece);
		assertEquals(main, sheet.read("Homes.java"));
		assertTrue(sheet.read("src/Settings.java").contains("@ConfigValue"));
		assertTrue(sheet.read("res/config.yml").contains("settings:"));
	}

	@Test
	void refusesNamesThatWouldNotWork() {
		for (var wrong : List.of(new String[]{"homes", "com.example"}, new String[]{"../X", "com.example"}, new String[]{"Homes", "com.class.x"}, new String[]{"Homes", "homes"}))
			assertThrows(IOException.class, () -> Starter.plan(new Starter.Order(wrong[0], wrong[1], "", "1.21.11", "paper", null, null), MINECRAFT, null, null), wrong[0]);
		assertThrows(IOException.class, () -> Starter.plan(order("paper", new Code.Piece("command", "A", "a: b")), MINECRAFT, null, null));
	}

	@Test
	void writesOnlyWhatWasShownAndTakesItBack() throws IOException {
		Path made = folder.resolve("Homes");
		Starter.make(made, Starter.plan(order("paper"), MINECRAFT, null, null));
		var saved = new Computers(folder.resolve("server.json"));
		saved.project(made.toString(), true);
		var workshop = new Workshop(saved);
		var ask = new Workshop.Ask("", "other", null, "com.example:lib:1.0", "https://repo.example.com/x", false, false, null);
		var plan = workshop.plan(made.toString(), ask);
		assertEquals(1, plan.files().size());
		Path build = made.resolve("build.gradle.kts");
		String before = Files.readString(build);

		Files.writeString(build, before + "// changed by someone else\n");
		assertThrows(IOException.class, () -> workshop.apply(made.toString(), ask, plan.hash()));
		Files.writeString(build, before);
		workshop.apply(made.toString(), ask, plan.hash());
		assertTrue(Files.readString(build).contains("    maven(\"https://repo.example.com/x\")\n}"));
		assertEquals("com.example:lib", workshop.about(made.toString()).modules().getFirst().libraries().getFirst().at());
		workshop.undo(made.toString());
		assertEquals(before, Files.readString(build));
		assertThrows(IOException.class, () -> workshop.plan(folder.toString(), ask)); // not one of the user's projects
	}

	@Test
	void renamesALibraryOnlyWhereShadowCanDoIt() throws IOException {
		for (String shadow : List.of("com.gradleup.shadow", "io.github.goooler.shadow")) {
			var sheet = new Sheet(null);
			sheet.write("build.gradle.kts", "plugins {\n    id(\"" + shadow + "\") version \"8.1.8\"\n}\n\ndependencies {\n}\n\ntasks {\n    shadowJar {\n        archiveFileName.set(\"A.jar\")\n    }\n}\n");
			Workshop.bundle(sheet, new Workshop.Module("", "build.gradle.kts", "src/main/resources", "plugin.yml", null, 21), "a:b:1", "a.b", true, "my.plugin", null);
			String build = sheet.read("build.gradle.kts");
			assertTrue(build.contains("    implementation(\"a:b:1\") { isTransitive = false }\n"), build);
			assertEquals(shadow.startsWith("com."), build.contains("        relocate(\"a.b\", \"libs.my.plugin.b\")\n"), build);
		}
	}
}
