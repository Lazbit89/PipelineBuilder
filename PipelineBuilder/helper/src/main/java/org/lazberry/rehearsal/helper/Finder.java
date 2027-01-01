package org.lazberry.rehearsal.helper;

import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/** Looks for Minecraft servers on this computer. Only reads. */
final class Finder {
	/** @param sure the command is the one in use, not our guess */
	record Found(String name, String folder, String command, String stop, boolean sure) {}

	private static final Path MCSM = Path.of("/opt/mcsmanager/daemon/data/InstanceConfig");
	private static final int DEPTH = 4;
	/** A start command that needs no shell. */
	private static final Pattern JAVA = Pattern.compile("^\\s*(?:exec\\s+)?((?:/\\S*/)?java\\s[^$`|&;<>\\\\%]*-jar\\s[^$`|&;<>\\\\%]*?)\\s*$", Pattern.MULTILINE);

	/** @param known folders to leave out */
	static Collection<Found> find(List<Path> roots, Collection<String> known, long memoryMb) throws IOException {
		var found = new LinkedHashMap<String, Found>();
		mcsManager(found);
		for (Path root : roots) {
			if (!Files.isDirectory(root)) continue;
			Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), DEPTH, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) throws IOException {
					if (!folder.equals(root) && folder.getFileName().toString().startsWith(".") || folder.getFileName().toString().endsWith("-backups") || Files.exists(folder.resolve(".rehearsal"))) return FileVisitResult.SKIP_SUBTREE;
					boolean proxy = Files.exists(folder.resolve("velocity.toml"));
					if (!proxy && !Files.exists(folder.resolve("server.properties"))) return FileVisitResult.CONTINUE;
					String command = command(folder, proxy, memoryMb);
					if (command != null) found.putIfAbsent(folder.toString(), new Found(folder.getFileName().toString(), folder.toString(), command, proxy ? "shutdown" : "stop", false));
					return FileVisitResult.SKIP_SUBTREE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }

				@Override
				public FileVisitResult postVisitDirectory(Path folder, IOException e) { return FileVisitResult.CONTINUE; }
			});
		}
		found.keySet().removeAll(known);
		return found.values().stream().sorted((a, b) -> a.name().compareToIgnoreCase(b.name())).toList();
	}

	/** What a start script runs, or else what the jar would need. Null when there is nothing to run. */
	static String command(Path folder, boolean proxy, long memoryMb) throws IOException {
		try (var scripts = Files.newDirectoryStream(folder, "*.{sh,bat}")) {
			for (Path script : scripts) {
				if (!Files.isRegularFile(script) || Files.size(script) > 100_000) continue;
				var line = JAVA.matcher(new String(Files.readAllBytes(script), StandardCharsets.UTF_8).replace("\r", ""));
				if (line.find()) return line.group(1);
			}
		}
		String best = null;
		try (var jars = Files.newDirectoryStream(folder, "*.jar")) {
			for (Path jar : jars) {
				String name = jar.getFileName().toString();
				if (!runnable(jar) || name.matches(".*\\s.*")) continue;
				boolean likely = name.toLowerCase().matches(".*(paper|purpur|folia|leaf|pufferfish|spigot|velocity|server).*");
				if (best == null || likely) best = name;
			}
		}
		if (best == null) return null;
		long gb = proxy ? 1 : Math.clamp(memoryMb / 1024 / 4, 1, 4);
		return "java -Xms%1$dG -Xmx%1$dG -jar %2$s%3$s".formatted(gb, best, proxy ? "" : " nogui");
	}

	private static boolean runnable(Path jar) {
		try (var file = new JarFile(jar.toFile())) {
			return file.getManifest() != null && file.getManifest().getMainAttributes().getValue("Main-Class") != null;
		} catch (IOException e) {
			return false;
		}
	}

	private static void mcsManager(Map<String, Found> found) throws IOException {
		if (!Files.isReadable(MCSM)) return;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(MCSM, "*.json")) {
			for (Path file : files) {
				try {
					var config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
					String folder = Helper.text(config, "cwd");
					if (Helper.text(config, "type").startsWith("minecraft/java"))
						found.put(folder, new Found(Helper.text(config, "nickname"), folder, Helper.text(config, "startCommand"), Helper.text(config, "stopCommand"), true));
				} catch (IOException | RuntimeException e) {
					// Not one of theirs.
				}
			}
		}
	}

	private Finder() {}
}
