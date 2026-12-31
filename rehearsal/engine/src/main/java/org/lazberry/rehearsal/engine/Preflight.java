package org.lazberry.rehearsal.engine;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/** Everything that must hold before a copy of the server may run. Only reads the original. */
final class Preflight {
	/** @param running the original is on and will be asked to stop saving */
	static void check(Config config, List<PluginJar> plugins, PluginJar candidate, boolean allowNatives, boolean running) throws IOException, InterruptedException {
		Path server = config.serverFolder();
		Path work = config.workFolder();
		if (!Files.isRegularFile(server.resolve(config.jar()))) throw new Stop("서버 JAR이 없습니다: " + server.resolve(config.jar()));
		if (!Files.isRegularFile(Path.of(config.java()))) throw new Stop("Java 실행 파일이 없습니다: " + config.java());
		if (work.startsWith(server) || server.startsWith(work)) throw new Stop("작업 폴더는 서버 폴더와 분리되어 있어야 합니다.");

		var sameName = plugins.stream().filter(plugin -> plugin.name().equals(candidate.name())).toList();
		if (sameName.size() > 1) throw new Stop("같은 이름의 플러그인이 여러 개 있습니다: " + sameName.stream().map(plugin -> plugin.file().getFileName().toString()).toList());

		var withNatives = new ArrayList<>(plugins);
		withNatives.add(candidate);
		var names = withNatives.stream().filter(PluginJar::hasNatives).map(PluginJar::name).distinct().toList();
		if (!names.isEmpty() && !allowNatives)
			throw new Stop("네이티브 코드가 든 플러그인이 있습니다: " + names + "\n이 코드가 직접 통신하면 막지 못합니다. 괜찮다면 --allow-native를 붙여 다시 실행하세요.");

		long size = scan(server, running) + Databases.size(config);
		Files.createDirectories(work);
		long free = Files.getFileStore(work).getUsableSpace();
		if (free < size * 3) throw new Stop("디스크 공간이 부족합니다. 필요: %dMB, 여유: %dMB".formatted(size * 3 >> 20, free >> 20));

		long memory = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize() >> 20;
		long needed = config.maxHeapMb() + config.spareMemoryMb();
		if (memory < needed) throw new Stop("메모리가 부족합니다. 필요: %dMB, 여유: %dMB".formatted(needed, memory));
	}

	/** Refuses anything that would let the copy reach back into the original, and returns the folder's size. */
	private static long scan(Path server, boolean running) throws IOException {
		String path = server.toString().toLowerCase();
		var spellings = List.of(path, path.replace('\\', '/'), path.replace("\\", "\\\\"));
		long[] size = {0};
		Files.walkFileTree(server, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
				if (attributes.isOther()) throw link(folder); // a Windows junction
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				if (attributes.isSymbolicLink() || attributes.isOther()) throw link(file);
				size[0] += attributes.size();
				String name = file.getFileName().toString();
				if (name.equals("session.lock") && !running) checkStopped(file);
				if (attributes.size() < 1 << 20 && !server.relativize(file).startsWith("logs")
						&& name.matches(".*\\.(yml|yaml|json|toml|properties|conf|cfg|txt|xml)")) {
					String[] lines;
					try {
						lines = Files.readString(file, StandardCharsets.ISO_8859_1).split("\n");
					} catch (NoSuchFileException e) {
						return visitFileFailed(file, e);
					}
					for (int i = 0; i < lines.length; i++) {
						// Read as UTF-8 per line: the path may hold Korean letters.
						String line = new String(lines[i].getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8).toLowerCase();
						if (spellings.stream().anyMatch(line::contains))
							throw new Stop("설정에 원본 서버의 절대 경로가 있어 복제본이 원본을 바꿀 수 있습니다: " + server.relativize(file) + " " + (i + 1) + "번째 줄");
					}
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException error) throws IOException { return Clone.gone(file, error); }
		});
		return size[0];
	}

	private static Stop link(Path path) {
		return new Stop("서버 폴더에 링크가 있어 복제본이 원본을 바꿀 수 있습니다: " + path);
	}

	/** Minecraft holds this lock for as long as the world is open. */
	private static void checkStopped(Path lock) throws IOException {
		try (var channel = FileChannel.open(lock, StandardOpenOption.WRITE); var held = channel.tryLock()) {
			if (held == null) throw new Stop("이 앱이 켜지 않은 서버가 켜져 있습니다 (MCSManager 등). 그쪽에서 끈 뒤 앱에서 켜거나, 꺼진 채로 다시 하세요.");
		}
	}

	private Preflight() {}
}
