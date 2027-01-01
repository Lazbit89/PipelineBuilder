package org.lazberry.rehearsal.helper;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** The files in one server's folder. Nothing outside of it can be reached, not even through a link. */
final class ServerFiles {
	/** @param mode the last three digits of what chmod takes, as a number */
	record Item(String name, boolean folder, boolean link, long bytes, long time, int mode, String owner, String group) {}

	/** @param user who the helper runs as: only the owner of a file can change its permissions */
	record Listed(String user, List<Item> items) {}

	/** @param time when the file was last changed, to notice if someone else changes it meanwhile */
	record Text(String text, long time) {}

	/** @param path the real one; @param name what it is called in the list */
	record Ready(String path, String name) {}

	/** What a download needs to know. @param bytes of the one file, when there is no ZIP to make */
	record Pack(String name, boolean zip, long bytes, List<Ready> files) {}

	/** @param into the real folder that the ZIP is in */
	record Zipped(String zip, String into) {}

	private static final int MOST = 1 << 20;
	private final Path root;

	ServerFiles(String folder) throws IOException { root = Path.of(folder).toRealPath(); }

	/** The place itself, which may be a link or not be there yet. Its folder is checked. */
	private Path inside(String path) throws IOException {
		Path file = root.resolve(path).normalize();
		if (file.equals(root)) return root;
		if (!file.startsWith(root)) throw outside();
		Path near = file.getParent();
		while (!Files.exists(near, LinkOption.NOFOLLOW_LINKS)) near = near.getParent();
		if (!near.toRealPath().startsWith(root)) throw outside();
		return file;
	}

	/** Where the path really leads. */
	private Path real(String path) throws IOException {
		Path file;
		try {
			file = inside(path).toRealPath();
		} catch (NoSuchFileException e) {
			throw new IOException("This file is no longer there: " + path);
		}
		if (!file.startsWith(root)) throw outside();
		return file;
	}

	/** Something in the folder, not the folder itself. */
	private Path one(String path) throws IOException {
		Path file = inside(path);
		if (file.equals(root)) throw new IOException("The server's folder itself cannot be changed here.");
		return file;
	}

	private static IOException outside() { return new IOException("This leads out of the server's folder."); }

	Listed list(String path) throws IOException {
		var items = new ArrayList<Item>();
		try (var all = Files.newDirectoryStream(real(path))) {
			for (Path file : all) {
				try {
					items.add(item(file));
				} catch (NoSuchFileException e) {
					// Gone in the meantime.
				}
			}
		} catch (AccessDeniedException e) {
			throw new IOException("There is no permission to open this folder.");
		}
		items.sort(Comparator.comparing(Item::folder).reversed().thenComparing(Item::name, String.CASE_INSENSITIVE_ORDER));
		return new Listed(System.getProperty("user.name"), items);
	}

	private static Item item(Path file) throws IOException {
		boolean link = Files.isSymbolicLink(file);
		// A link that leads nowhere is shown as itself.
		var at = Files.readAttributes(file, "unix:mode,size,lastModifiedTime,isDirectory,owner,group", link && !Files.exists(file) ? new LinkOption[] {LinkOption.NOFOLLOW_LINKS} : new LinkOption[0]);
		return new Item(file.getFileName().toString(), (boolean) at.get("isDirectory"), link, (long) at.get("size"), ((FileTime) at.get("lastModifiedTime")).toMillis(),
				(int) at.get("mode") & 0777, at.get("owner").toString(), at.get("group").toString());
	}

	Text read(String path) throws IOException {
		Path file = real(path);
		if (!Files.isRegularFile(file)) throw new IOException("This is not a file.");
		if (Files.size(file) > MOST) throw new IOException("This file is too large to open here. Download it instead.");
		long time = Files.getLastModifiedTime(file).toMillis();
		try {
			String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
			if (text.indexOf('\0') < 0) return new Text(text, time);
		} catch (CharacterCodingException e) {
			// Said below.
		} catch (AccessDeniedException e) {
			throw new IOException("There is no permission to read this file.");
		}
		throw new IOException("This is not a text file. Download it instead.");
	}

	/** The content from before stays next to it, as NAME.old. @param time when the file was changed last, 0 for a new one; @return what read gives now */
	Text write(String path, String text, long time) throws IOException {
		if (time == 0) {
			Path fresh = one(path);
			name(fresh.getFileName().toString());
			Files.writeString(fresh, text, java.nio.file.StandardOpenOption.CREATE_NEW);
			return read(path);
		}
		Path file = real(path);
		if (Files.getLastModifiedTime(file).toMillis() != time) throw new IOException("This file has changed on the computer since you opened it. Copy your changes, then open it again.");
		try {
			Files.copy(file, file.resolveSibling(file.getFileName() + ".old"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
			Config.replace(file, text.getBytes(StandardCharsets.UTF_8));
		} catch (AccessDeniedException e) {
			throw new IOException("There is no permission to change this file.");
		}
		return read(path);
	}

	void folder(String path) throws IOException {
		Path folder = one(path);
		name(folder.getFileName().toString());
		if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException("This name is already taken: " + folder.getFileName());
		Files.createDirectory(folder);
	}

	void rename(String path, String name) throws IOException {
		Path file = one(path), next = file.resolveSibling(name(name));
		if (Files.exists(next, LinkOption.NOFOLLOW_LINKS)) throw new IOException("This name is already taken: " + name);
		Files.move(file, next);
	}

	private static String name(String name) throws IOException {
		if (name.isBlank() || name.equals(".") || name.equals("..") || name.contains("/") || name.chars().anyMatch(Character::isISOControl) || name.getBytes(StandardCharsets.UTF_8).length > 200)
			throw new IOException("This name cannot be used: " + name);
		return name;
	}

	/** All or nothing, except when the disk itself fails halfway. Nothing is replaced. */
	void move(List<String> paths, String to) throws IOException {
		Path into = real(to);
		if (!Files.isDirectory(into)) throw new IOException("This is not a folder: " + to);
		var files = new ArrayList<Path>();
		var taken = new ArrayList<String>();
		for (String path : paths) {
			Path file = one(path);
			String name = file.getFileName().toString();
			if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("This file is no longer there: " + path);
			if (into.startsWith(file.getParent().toRealPath().resolve(name))) throw new IOException("A folder cannot be moved into itself: " + name);
			if (Files.exists(into.resolve(name), LinkOption.NOFOLLOW_LINKS)) taken.add(name);
			files.add(file);
		}
		if (!taken.isEmpty()) throw new IOException("Nothing was moved. Already there: " + String.join(", ", taken.subList(0, Math.min(6, taken.size()))) + (taken.size() > 6 ? " …" : ""));
		int moved = 0;
		try {
			for (Path file : files) {
				Files.move(file, into.resolve(file.getFileName()));
				moved++;
			}
		} catch (FileSystemException e) {
			throw new IOException((e instanceof AccessDeniedException ? "There is no permission to move this: " : "This could not be moved: ") + files.get(moved).getFileName() + "\nMoved before that: " + moved);
		}
	}

	void delete(List<String> paths) throws IOException {
		var files = new ArrayList<Path>();
		for (String path : paths) files.add(one(path));
		for (Path file : files) remove(file);
	}

	/** Links are removed, not what they lead to. */
	private static void remove(Path start) throws IOException {
		Files.walkFileTree(start, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes at) throws IOException {
				Files.delete(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path folder, IOException e) throws IOException {
				if (e != null) throw e;
				Files.delete(folder);
				return FileVisitResult.CONTINUE;
			}
		});
	}

	/** @param digits as for chmod; @param inside also what is in the folder. Files in there can only be run if they could be before. */
	void mode(String path, String digits, boolean inside) throws IOException {
		if (!digits.matches("[0-7]{3}")) throw new IOException("These permissions cannot be used: " + digits);
		int mode = Integer.parseInt(digits, 8);
		one(path);
		Path start = real(path);
		if (!inside) {
			change(start, mode);
			return;
		}
		var failed = new ArrayList<IOException>();
		Files.walkFileTree(start, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes at) {
				return at.isSymbolicLink() ? FileVisitResult.CONTINUE : set(file, (get(file) & 0111) != 0 ? mode : mode & ~0111);
			}

			// After its content, because without permission to open the folder that could not be reached any more.
			@Override
			public FileVisitResult postVisitDirectory(Path folder, IOException e) { return set(folder, mode); }

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) {
				failed.add(e);
				return FileVisitResult.CONTINUE;
			}

			private int get(Path file) {
				try {
					return (int) Files.getAttribute(file, "unix:mode");
				} catch (IOException e) {
					return 0; // setting it will fail too, and say so
				}
			}

			private FileVisitResult set(Path file, int to) {
				try {
					change(file, to);
				} catch (IOException e) {
					failed.add(e);
				}
				return FileVisitResult.CONTINUE;
			}
		});
		if (!failed.isEmpty()) throw new IOException("Not everything in the folder could be changed. Failed: " + failed.size() + "\n" + failed.getFirst().getMessage());
	}

	/** Leaves the bits alone that are not shown, such as the one that hands a folder's group on. */
	private static void change(Path file, int mode) throws IOException {
		try {
			Files.setAttribute(file, "unix:mode", (int) Files.getAttribute(file, "unix:mode") & 07000 | mode);
		} catch (FileSystemException e) {
			throw new IOException("Only the owner can change the permissions: " + file.getFileName() + " (" + Files.getOwner(file) + ")");
		}
	}

	/** Puts a file that has arrived completely in its place, in one step. A running server keeps the one it has open. */
	void place(Path upload, String path, boolean replace) throws IOException {
		Path next = null;
		try {
			Path file = one(path);
			if (Files.exists(file)) {
				if (Files.isDirectory(file)) throw new IOException("There is a folder with this name: " + file.getFileName());
				if (!replace) throw new IOException("This name is already taken: " + file.getFileName());
				file = real(path);
				Files.setAttribute(upload, "unix:mode", Files.getAttribute(file, "unix:mode"));
			} else {
				for (Path part : root.relativize(file)) name(part.toString());
			}
			Files.createDirectories(file.getParent());
			next = file.resolveSibling("." + file.getFileName() + ".upload");
			Files.move(upload, next, StandardCopyOption.REPLACE_EXISTING); // may be from another disk, which takes time
			Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (AccessDeniedException e) {
			throw new IOException("There is no permission to put files into this folder.");
		} finally {
			Files.deleteIfExists(upload);
			if (next != null) Files.deleteIfExists(next);
		}
	}

	Pack pack(List<String> paths) throws IOException {
		var files = new ArrayList<Ready>();
		for (String path : paths) {
			Path file = real(path);
			if (!Files.isReadable(file)) throw new IOException("There is no permission to read this.");
			files.add(new Ready(file.toString(), (file.equals(root) ? root : inside(path)).getFileName().toString()));
		}
		Path first = Path.of(files.getFirst().path);
		boolean zip = files.size() > 1 || Files.isDirectory(first);
		String name = files.size() > 1 ? inside(paths.getFirst()).getParent().getFileName().toString() : files.getFirst().name;
		return new Pack(zip ? name + ".zip" : name, zip, Files.size(first), files);
	}

	Zipped zipped(String path) throws IOException {
		Path file = real(path);
		if (!Files.isRegularFile(file)) throw new IOException("This is not a file.");
		return new Zipped(file.toString(), one(path).getParent().toRealPath().toString());
	}

	/**
	 * Unpacks next to the ZIP into a new folder, so nothing that is there is touched. The folder appears once it is complete.
	 * Says "N" for each percent, and "done NAME" at the end. Stops when nobody listens any more.
	 */
	static void unzip(Path file, Path into, PrintStream said) throws IOException {
		Path part = into.resolve("." + UUID.randomUUID() + ".unzip");
		try (var zip = open(file)) {
			var places = new LinkedHashMap<ZipEntry, List<String>>();
			var tops = new HashSet<String>();
			long all = 0, done = 0, told = 0;
			for (var entry : Collections.list(zip.entries())) {
				var place = new ArrayList<String>();
				for (String name : entry.getName().replace('\\', '/').split("/")) {
					if (name.isEmpty() || name.equals(".")) continue;
					if (name.equals("..")) throw new IOException("This ZIP is not safe: a file in it leads out of its folder.");
					place.add(name(name));
				}
				if (place.isEmpty()) continue;
				places.put(entry, place);
				tops.add(place.size() > 1 || entry.isDirectory() ? place.getFirst() : "");
				all += Math.max(0, entry.getSize());
			}
			if (places.isEmpty()) throw new IOException("This ZIP is empty.");
			// A running server must still be able to save.
			if (Files.getFileStore(into).getUsableSpace() - all < 1L << 30) throw new IOException("There is not enough room on the disk of the computer. Unpacked, this needs " + (all >> 20) + " MB.");
			boolean own = tops.size() == 1 && !tops.contains(""); // it brings its folder along
			Files.createDirectory(part);
			byte[] bytes = new byte[1 << 16];
			for (var each : places.entrySet()) {
				var entry = each.getKey();
				Path to = part;
				for (String name : own ? each.getValue().subList(1, each.getValue().size()) : each.getValue()) to = to.resolve(name);
				if (entry.isDirectory() || to.equals(part)) {
					Files.createDirectories(to);
					continue;
				}
				Files.createDirectories(to.getParent());
				var sum = new CRC32();
				try (var in = zip.getInputStream(entry); var out = Files.newOutputStream(to)) {
					for (int n; (n = in.read(bytes)) > 0; ) {
						out.write(bytes, 0, n);
						sum.update(bytes, 0, n);
						if ((done += n) > all) throw new ZipException();
						if (System.nanoTime() - told < 200_000_000) continue;
						told = System.nanoTime();
						said.println(done * 100 / all);
						if (said.checkError()) throw new IOException("Cancelled.");
					}
				}
				if (sum.getValue() != entry.getCrc()) throw new ZipException();
				if (entry.getTime() > 0) Files.setLastModifiedTime(to, FileTime.fromMillis(entry.getTime()));
			}
			String name = own ? tops.iterator().next() : file.getFileName().toString().replaceFirst("(?i)\\.zip$", ""), free = name;
			for (int i = 2; Files.exists(into.resolve(free), LinkOption.NOFOLLOW_LINKS); i++) free = name + " " + i;
			Files.move(part, into.resolve(free), StandardCopyOption.ATOMIC_MOVE);
			said.println("done " + free);
		} catch (ZipException e) {
			throw damaged();
		} catch (AccessDeniedException e) {
			throw new IOException("There is no permission to put files into this folder.");
		} finally {
			if (Files.exists(part)) remove(part);
		}
	}

	private static IOException damaged() { return new IOException("This ZIP is damaged, or it has a password."); }

	/** Windows in Korean writes names the old way into ZIPs. */
	private static ZipFile open(Path file) throws IOException {
		for (String names : List.of("UTF-8", "MS949"))
			try {
				return new ZipFile(file.toFile(), Charset.forName(names));
			} catch (ZipException e) {
				// The next one, if there is one.
			}
		throw damaged();
	}

	static void receive(Path folder, InputStream from, PrintStream answers) throws IOException {
		Files.createDirectories(folder);
		// What a lost connection left behind.
		try (var old = Files.newDirectoryStream(folder, file -> Files.getLastModifiedTime(file).toMillis() < System.currentTimeMillis() - 86_400_000)) {
			for (Path file : old) Files.delete(file);
		}
		var in = new DataInputStream(from);
		while (true) {
			long left;
			try {
				left = in.readLong();
			} catch (EOFException e) {
				return;
			}
			Path file = folder.resolve(UUID.randomUUID().toString());
			boolean whole = false;
			try (var out = Files.newOutputStream(file)) {
				byte[] part = new byte[1 << 16];
				for (int n; left > 0; left -= n) {
					n = in.read(part, 0, (int) Math.min(left, part.length));
					if (n < 0) return;
					out.write(part, 0, n);
				}
				whole = true;
			} finally {
				if (!whole) Files.deleteIfExists(file);
			}
			answers.println("file " + file.getFileName());
			answers.flush();
		}
	}

	static void send(Pack pack) throws IOException {
		try (var out = new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 1 << 16)) {
			if (pack.zip) zip(pack.files, out);
			else Files.copy(Path.of(pack.files.getFirst().path), out);
		}
	}

	/** Links are left out: they may lead anywhere. */
	static void zip(List<Ready> files, OutputStream to) throws IOException {
		var zip = new ZipOutputStream(to);
		zip.setLevel(Deflater.BEST_SPEED);
		for (var file : files) zip(Path.of(file.path), file.name, zip);
		zip.finish();
	}

	private static void zip(Path start, String called, ZipOutputStream zip) throws IOException {
		Files.walkFileTree(start, new SimpleFileVisitor<>() {
			private String name(Path file) { return file.equals(start) ? called : called + "/" + start.relativize(file).toString().replace('\\', '/'); }

			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes at) throws IOException {
				zip.putNextEntry(new ZipEntry(name(folder) + "/"));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes at) throws IOException {
				if (!at.isRegularFile()) return FileVisitResult.CONTINUE;
				try (var in = Files.newInputStream(file)) {
					var entry = new ZipEntry(name(file));
					entry.setLastModifiedTime(at.lastModifiedTime());
					zip.putNextEntry(entry);
					in.transferTo(zip);
				} catch (NoSuchFileException e) {
					// A running server removes files all the time.
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
				if (e instanceof NoSuchFileException) return FileVisitResult.CONTINUE;
				throw e;
			}
		});
	}
}
