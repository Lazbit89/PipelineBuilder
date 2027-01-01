package org.lazberry.rehearsal.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ServerFilesTest {
	@TempDir Path folder;

	private ServerFiles files() throws IOException {
		Files.createDirectories(folder.resolve("server/plugins/빈 폴더"));
		Files.writeString(folder.resolve("server/plugins/config.yml"), "이름: 값\r\n");
		Files.writeString(folder.resolve("secret.txt"), "not yours");
		return new ServerFiles(folder.resolve("server").toString());
	}

	@Test
	void staysInTheFolder() throws Exception {
		var files = files();
		for (String path : List.of("../secret.txt", "plugins/../../secret.txt", folder.resolve("secret.txt").toString(), "../new/file")) {
			assertThrows(IOException.class, () -> files.read(path), path);
			assertThrows(IOException.class, () -> files.pack(List.of(path)), path);
			assertThrows(IOException.class, () -> files.zipped(path), path);
			assertThrows(IOException.class, () -> files.delete(List.of("plugins/config.yml", path)), path);
			assertThrows(IOException.class, () -> files.move(List.of("plugins/config.yml", path), ""), path);
			assertThrows(IOException.class, () -> files.move(List.of("plugins"), path), path);
			assertThrows(IOException.class, () -> files.folder(path), path);
			assertThrows(IOException.class, () -> files.rename(path, "x"), path);
		}
		assertThrows(IOException.class, () -> files.rename("plugins/config.yml", "../../out.yml"));
		for (String root : List.of("", ".", "plugins/..")) assertThrows(IOException.class, () -> files.delete(List.of(root)), root);
		assertEquals("not yours", Files.readString(folder.resolve("secret.txt")));
		assertTrue(Files.exists(folder.resolve("server/plugins/config.yml")));
	}

	@Test
	void editsText() throws Exception {
		var files = files();
		Path file = folder.resolve("server/plugins/config.yml");
		var opened = files.read("plugins/config.yml");
		assertEquals("이름: 값\r\n", opened.text());
		Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(opened.time() - 5000));
		assertThrows(IOException.class, () -> files.write("plugins/config.yml", "x", opened.time()));
		assertEquals("새 값\n", files.write("plugins/config.yml", "새 값\n", files.read("plugins/config.yml").time()).text());
		assertEquals("이름: 값\r\n", Files.readString(folder.resolve("server/plugins/config.yml.old")));
		Files.write(file, new byte[] {1, 0, 2});
		assertThrows(IOException.class, () -> files.read("plugins/config.yml"));
		Files.write(file, new byte[] {(byte) 0xff, (byte) 0xfe});
		assertThrows(IOException.class, () -> files.read("plugins/config.yml"));
	}

	@Test
	void receivesOnlyWholeFiles() throws Exception {
		var sent = new ByteArrayOutputStream();
		var out = new DataOutputStream(sent);
		out.writeLong(5);
		out.write("hello".getBytes(StandardCharsets.UTF_8));
		out.writeLong(0);
		out.writeLong(100);
		out.write("cut off".getBytes(StandardCharsets.UTF_8));
		var said = new ByteArrayOutputStream();
		ServerFiles.receive(folder.resolve("uploads"), new ByteArrayInputStream(sent.toByteArray()), new PrintStream(said));
		var names = said.toString(StandardCharsets.UTF_8).lines().map(line -> line.substring(5)).toList();
		assertEquals(2, names.size());
		assertEquals("hello", Files.readString(folder.resolve("uploads").resolve(names.getFirst())));
		try (var left = Files.list(folder.resolve("uploads"))) {
			assertEquals(2, left.count());
		}
	}

	@Test
	void packsAFolder() throws Exception {
		var files = files();
		assertFalse(files.pack(List.of("plugins/config.yml")).zip());
		var pack = files.pack(List.of("plugins/config.yml", "plugins/빈 폴더"));
		assertEquals("plugins.zip", pack.name());
		assertEquals(List.of("config.yml", "빈 폴더"), pack.files().stream().map(ServerFiles.Ready::name).toList());
		var packed = new ByteArrayOutputStream();
		ServerFiles.zip(files.pack(List.of("plugins")).files(), packed);
		var names = new ArrayList<String>();
		try (var zip = new ZipInputStream(new ByteArrayInputStream(packed.toByteArray()))) {
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) names.add(entry.getName());
		}
		assertEquals(List.of("plugins/", "plugins/config.yml", "plugins/빈 폴더/"), names.stream().sorted().toList());
	}

	@Test
	void movesAllOrNothing() throws Exception {
		var files = files();
		Path server = folder.resolve("server");
		Files.writeString(server.resolve("a.txt"), "a");
		Files.writeString(server.resolve("config.yml"), "mine");
		assertThrows(IOException.class, () -> files.move(List.of("a.txt", "config.yml"), "plugins"));
		assertThrows(IOException.class, () -> files.move(List.of("a.txt", "plugins"), "plugins/빈 폴더"));
		assertThrows(IOException.class, () -> files.move(List.of("a.txt", "gone.txt"), "plugins"));
		assertThrows(IOException.class, () -> files.move(List.of("a.txt"), "config.yml"));
		assertEquals("a", Files.readString(server.resolve("a.txt")));
		files.move(List.of("a.txt", "plugins/config.yml"), "plugins/빈 폴더");
		assertEquals("a", Files.readString(server.resolve("plugins/빈 폴더/a.txt")));
		assertEquals("이름: 값\r\n", Files.readString(server.resolve("plugins/빈 폴더/config.yml")));
		assertEquals("mine", Files.readString(server.resolve("config.yml")));
	}

	@Test
	void unpacksIntoANewFolder() throws Exception {
		files();
		Path server = folder.resolve("server");
		assertEquals("plugins 2", unzip(zip("with its folder", StandardCharsets.UTF_8, "plugins/", "plugins/a/b.txt", "plugins/c.txt")));
		assertEquals("plugins/a/b.txt", Files.readString(server.resolve("plugins 2/a/b.txt")));
		assertEquals("loose", unzip(zip("loose", StandardCharsets.UTF_8, "x/a.txt", "b.txt")));
		assertEquals("b.txt", Files.readString(server.resolve("loose/b.txt")));
		assertEquals("old", unzip(zip("old", Charset.forName("MS949"), "설정.yml", "sub\\b.yml")));
		assertTrue(Files.exists(server.resolve("old/설정.yml")) && Files.exists(server.resolve("old/sub/b.yml")));

		Path bad = zip("bad", StandardCharsets.UTF_8, "ok.txt", "a/../../../secret.txt");
		assertThrows(IOException.class, () -> unzip(bad));
		Path broken = zip("broken", StandardCharsets.UTF_8, "ok.txt", "some longer name.txt");
		byte[] bytes = Files.readAllBytes(broken);
		bytes[30 + "ok.txt".length() + 2] ^= 1; // in the content of the first
		Files.write(broken, bytes);
		assertThrows(IOException.class, () -> unzip(broken));
		Files.writeString(broken, "no zip");
		assertThrows(IOException.class, () -> unzip(broken));
		assertEquals("not yours", Files.readString(folder.resolve("secret.txt")));
		try (var left = Files.list(server)) {
			assertEquals(List.of("bad.zip", "broken.zip", "loose", "loose.zip", "old", "old.zip", "plugins", "plugins 2", "with its folder.zip"), left.map(file -> file.getFileName().toString()).sorted().toList());
		}
	}

	/** The content of each file is its name. */
	private Path zip(String name, Charset names, String... files) throws IOException {
		Path zip = folder.resolve("server").resolve(name + ".zip");
		try (var out = new ZipOutputStream(Files.newOutputStream(zip), names)) {
			for (String file : files) {
				out.putNextEntry(new ZipEntry(file));
				if (!file.endsWith("/")) out.write(file.getBytes(StandardCharsets.UTF_8));
			}
		}
		return zip;
	}

	private static String unzip(Path zip) throws IOException {
		var said = new ByteArrayOutputStream();
		ServerFiles.unzip(zip, zip.getParent(), new PrintStream(said, true, StandardCharsets.UTF_8));
		return said.toString(StandardCharsets.UTF_8).lines().toList().getLast().substring(5);
	}

	@Test
	@EnabledOnOs(OS.LINUX)
	void showsAndChangesPermissions() throws Exception {
		var files = files();
		Path server = folder.resolve("server"), script = server.resolve("plugins/start.sh"), config = server.resolve("plugins/config.yml");
		Files.writeString(script, "#!/bin/sh");
		files.mode("plugins/start.sh", "755", false);
		files.mode("plugins/config.yml", "640", false);
		assertEquals(List.of(0777 & mode(server.resolve("plugins/빈 폴더")), 0640, 0755), files.list("plugins").items().stream().map(ServerFiles.Item::mode).toList());
		Files.createSymbolicLink(server.resolve("plugins/out"), folder.resolve("secret.txt"));
		int before = mode(folder.resolve("secret.txt"));

		files.mode("plugins", "700", true);
		assertEquals(0700, mode(server.resolve("plugins")));
		assertEquals(0700, mode(script));
		assertEquals(0600, mode(config)); // not something to run
		assertEquals(before, mode(folder.resolve("secret.txt")));
		assertThrows(IOException.class, () -> files.mode("plugins", "7777", false));
		assertThrows(IOException.class, () -> files.mode("", "700", false));
		assertThrows(IOException.class, () -> files.mode("plugins/out", "777", false));
		assertThrows(IOException.class, () -> files.read("plugins/out"));
		assertThrows(IOException.class, () -> files.pack(List.of("plugins/out")));
		files.delete(List.of("plugins/out"));
		assertTrue(Files.exists(folder.resolve("secret.txt")));
	}

	@Test
	@EnabledOnOs(OS.LINUX)
	void putsUploadsInPlace() throws Exception {
		var files = files();
		Path config = folder.resolve("server/plugins/config.yml");
		files.mode("plugins/config.yml", "600", false);
		assertThrows(IOException.class, () -> files.place(upload("new"), "plugins/config.yml", false));
		files.place(upload("new"), "plugins/config.yml", true);
		assertEquals("new", Files.readString(config));
		assertEquals(0600, mode(config));
		files.place(upload("deep"), "plugins/새 폴더/a/b.txt", false);
		assertEquals("deep", Files.readString(folder.resolve("server/plugins/새 폴더/a/b.txt")));
		assertThrows(IOException.class, () -> files.place(upload("x"), "plugins", true));
		assertThrows(IOException.class, () -> files.place(upload("x"), "../secret.txt", true));
		Files.createSymbolicLink(folder.resolve("server/way"), folder);
		assertThrows(IOException.class, () -> files.place(upload("x"), "way/secret.txt", true));
		assertEquals("not yours", Files.readString(folder.resolve("secret.txt")));
		try (var left = Files.list(folder)) {
			assertEquals(List.of("secret.txt", "server"), left.map(file -> file.getFileName().toString()).sorted().toList());
		}
	}

	private Path upload(String text) throws IOException { return Files.writeString(folder.resolve("upload"), text); }

	private static int mode(Path file) throws IOException { return (int) Files.getAttribute(file, "unix:mode") & 0777; }
}
