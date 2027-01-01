package org.lazberry.rehearsal.app;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Makes projects and changes them. Everything is shown before it is written. */
final class Workshop {
	/** A part of a project that makes a plugin. @param path empty for the project itself; @param build its Gradle file; @param described plugin.yml or paper-plugin.yml; @param main the file of its main class, or null; the paths are inside the project */
	record Module(String path, String build, String resources, String described, String main, int java) {}

	/** @param id of the known library, or null; @param loose whether the app can take it out */
	record Used(String at, String version, String scope, String id, boolean loose) {}

	/** What a module is, for the page. @param lrf whether it uses LRF; @param needs the plugins it cannot load without; @param uses the ones it can do without */
	record About(String path, String plugin, String version, String minecraft, int java, String main, boolean lrf, List<Used> libraries, List<String> needs, List<String> uses) {}

	/** @param editor its name, or null when none was found; @param undo what the last change was to, or null */
	record Project(List<About> modules, String editor, List<String> undo) {}

	/** @param group the package the last project is in; @param parent where projects are kept; @param suggested the version to start with; @param javas the ones installed here */
	record Options(List<Libraries.Minecraft> minecraft, String suggested, String group, String parent, List<Integer> javas, String lrf, String problem) {}

	/** @param what library, other, drop or code; @param id of a library; @param at group:artifact:version, or without the version to drop it; @param optional whether the plugin loads without it; @param bundled whether it goes into the JAR, since no plugin on the server has it */
	record Ask(String module, String what, String id, String at, String repository, boolean optional, boolean bundled, Code.Piece piece) {}

	record Plan(List<Sheet.File> files, String hash) {}

	record Folders(String path, String parent, List<String> names) {}

	private static final Set<String> SKIPPED = Set.of("build", "out", "target", "run", "node_modules", "src", "gradle");
	private static final Pattern DEPENDENCY = Pattern.compile("(?m)^[ \\t]*(implementation|api|compileOnly|compileOnlyApi|runtimeOnly|shadow|annotationProcessor|testImplementation)[ \\t(]+(?:platform\\()?[\"']([^:\"'\\s]+:[^:\"'\\s]+)(?::([^\"'\\s]+))?[\"'][^\\n]*$"),
			TOOLCHAIN = Pattern.compile("JavaLanguageVersion\\.of\\((\\d+)\\)|release(?:\\.set\\(| *= *)(\\d+)|VERSION_(\\d+)"), API = Pattern.compile("paper-api:(\\d+(?:\\.\\d+)+?)(?:-R0|\\.build)|paperDevBundle\\([\"'](\\d+(?:\\.\\d+)+?)(?:-R0|\\.build)"),
			SHADOW = Pattern.compile("id[ (]+[\"']([\\w.]*shadow)[\"']\\)?"), VERSION = Pattern.compile("(?m)^\\s*version\\s*=\\s*[\"']([^\"']+)[\"']");
	private static final List<String> LRF_NAMES = List.of("Components", "Commands", "Inject", "ConfigValue", "Task", "Tasks");

	private final Computers saved;
	private final Libraries libraries = new Libraries();
	private final Map<String, List<Sheet.Change>> last = new HashMap<>();

	Workshop(Computers saved) { this.saved = saved; }

	Options options() throws IOException {
		var projects = saved.projects();
		Path home = Path.of(System.getProperty("user.home"));
		Path parent = projects.isEmpty() ? null : Path.of(projects.getFirst()).getParent();
		if (parent == null) parent = Files.isDirectory(home.resolve("IdeaProjects")) ? home.resolve("IdeaProjects") : home.resolve("Plugins");
		var javas = Projects.installed().stream().map(Projects.Java::version).distinct().sorted().toList();
		String lrf = lrf() == null ? null : lrf().toString();
		try {
			var all = libraries.minecraft();
			String used = null;
			for (String project : projects) {
				if (used == null) used = minecraft(gradle(Path.of(project), ""));
			}
			String wanted = used;
			if (all.stream().noneMatch(one -> one.version().equals(wanted))) used = all.stream().filter(one -> !one.trial()).findFirst().orElse(all.getFirst()).version();
			return new Options(all, used, group(projects), parent.toString(), javas, lrf, null);
		} catch (IOException e) {
			return new Options(List.of(), null, null, parent.toString(), javas, lrf, said(e));
		}
	}

	private static String group(List<String> projects) {
		for (String project : projects)
			try {
				for (var module : modules(Path.of(project))) {
					String home = home(new Sheet(Path.of(project)), module);
					if (home.contains(".")) return home.substring(0, home.lastIndexOf('.'));
				}
			} catch (IOException e) {
				// The next one may tell.
			}
		return "com.example";
	}

	private static String said(Exception e) { return e.getMessage() == null ? e.toString() : e.getMessage(); }

	/** Next to the projects that are known, since that is where the user keeps theirs. @return null when it is not there */
	private Path lrf() {
		for (String project : saved.projects())
			for (Path near = Path.of(project).getParent(); near != null && near.getNameCount() > 1; near = near.getParent())
				if (Files.exists(near.resolve("LRF/src/main/java/org/lazberry/lrf/LazberryRegistryFramework.java"))) return near.resolve("LRF");
		return null;
	}

	/** @param path empty for the drives; only names of folders are read */
	static Folders folders(String path) throws IOException {
		if (path.isBlank()) {
			var drives = new ArrayList<String>();
			for (var root : java.io.File.listRoots()) drives.add(root.getPath());
			return new Folders("", null, drives);
		}
		Path folder = path(path);
		while (folder != null && !Files.isDirectory(folder)) folder = folder.getParent(); // what was typed may not be there yet
		if (folder == null) return folders("");
		var inside = folder.toFile().listFiles(file -> file.isDirectory() && !file.isHidden() && !file.getName().startsWith(".") && !file.getName().startsWith("$"));
		if (inside == null) throw new IOException("This folder cannot be read: " + folder);
		var names = new ArrayList<String>();
		for (var file : inside) names.add(file.getName());
		names.sort(String.CASE_INSENSITIVE_ORDER);
		return new Folders(folder.toString(), folder.getParent() == null ? "" : folder.getParent().toString(), names);
	}

	private static Path path(String typed) throws IOException {
		try {
			var path = Path.of(typed.replace("\"", "").strip());
			if (!path.isAbsolute()) throw new IOException("Give the whole path of the folder, like C:\\Projects.");
			return path.normalize();
		} catch (InvalidPathException e) {
			throw new IOException("There is no such folder: " + typed);
		}
	}

	private Sheet started(Starter.Order order) throws IOException {
		var minecraft = libraries.minecraft().stream().filter(one -> one.version().equals(order.minecraft())).findFirst().orElseThrow(() -> new IOException("There is no such record."));
		return Starter.plan(order, minecraft, lrf(), libraries);
	}

	Plan plan(Starter.Order order) throws IOException {
		var sheet = started(order);
		return new Plan(sheet.shown(), sheet.hash());
	}

	/** @return the folder of the new project */
	synchronized String make(Starter.Order order) throws IOException {
		var sheet = started(order);
		if (order.parent() == null || order.parent().isBlank()) throw new IOException("Give the whole path of the folder, like C:\\Projects.");
		Path folder = path(order.parent()).resolve(order.name());
		Starter.make(folder, sheet);
		saved.project(folder.toString(), true);
		return folder.toString();
	}

	private Path known(String folder) throws IOException {
		if (!saved.projects().contains(folder)) throw new IOException("There is no such record.");
		return Path.of(folder);
	}

	synchronized Project about(String folder) throws IOException {
		Path root = known(folder);
		var sheet = new Sheet(root);
		var all = new ArrayList<About>();
		for (var module : modules(root)) {
			Map<?, ?> described = yaml(sheet.read(module.resources + "/" + module.described));
			String gradle = gradle(root, module.build), build = sheet.read(module.build), version = text(described.get("version"));
			if (version.contains("$") || version.contains("@") || version.contains("{")) {
				var given = VERSION.matcher(gradle);
				version = given.find() ? given.group(1) : "";
			}
			all.add(new About(module.path, text(described.get("name")), version, minecraft(gradle), module.java, module.main, !lrf(root, module).isEmpty(), used(build), names(described.get("depend")), names(described.get("softdepend"))));
		}
		var changed = last.get(folder);
		return new Project(all, Editor.name(), changed == null ? null : changed.stream().map(Sheet.Change::path).toList());
	}

	private static List<Used> used(String build) {
		var all = new ArrayList<Used>();
		for (var found : DEPENDENCY.matcher(build == null ? "" : build).results().toList()) {
			String at = found.group(2), scope = found.group(1);
			if (at.equals("io.papermc.paper:paper-api") || scope.equals("annotationProcessor") || scope.startsWith("test")) continue;
			String line = found.group(), id = Libraries.ALL.stream().filter(one -> one.at().equalsIgnoreCase(at)).map(Libraries.Library::id).findFirst().orElse(null);
			all.add(new Used(at, found.group(3) == null ? "" : found.group(3), scope, id, line.chars().filter(c -> c == '{').count() == line.chars().filter(c -> c == '}').count()));
		}
		return all;
	}

	private synchronized Sheet changed(Path root, Ask ask) throws IOException {
		var module = modules(root).stream().filter(one -> one.path.equals(ask.module)).findFirst().orElseThrow(() -> new IOException("This project has no plugin: no plugin.yml or paper-plugin.yml was found in it."));
		var sheet = new Sheet(root);
		String home = home(sheet, module);
		try {
			switch (ask.what) {
				case "library" -> add(sheet, module, Libraries.get(ask.id), ask.optional, home, libraries);
				case "other" -> {
					if (ask.at == null || !ask.at.strip().matches("[\\w.-]+:[\\w.-]+:[\\w.+-]+")) throw new IOException("A library looks like com.example:library:1.0.");
					String repository = ask.repository == null ? "" : ask.repository.strip();
					if (!repository.isEmpty() && !repository.matches("https://[\\w.-]+(:\\d+)?(/[\\w./~-]*)?")) throw new IOException("The address of a repository starts with https://.");
					if (ask.bundled) bundle(sheet, module, ask.at.strip(), null, false, home, libraries);
					else depend(sheet, module, "compileOnly(\"" + ask.at.strip() + "\")", ask.at.strip(), null);
					if (!repository.isEmpty()) source(sheet, module, repository);
				}
				case "drop" -> drop(sheet, module, ask.at);
				case "code" -> {
					var lrf = lrf(root, module);
					String sources = module.main == null ? null : module.main.substring(0, module.main.lastIndexOf('/'));
					if (sources == null || !module.main.endsWith(".java")) throw new IOException("The app can only add code to a project whose main class is written in Java.");
					Code.add(sheet, new Code.Spot(sources, module.resources, module.described, home, module.main, lrf.isEmpty() ? null : lrf, lrf.getOrDefault("plugin", Starter.PLUGIN)), ask.piece);
				}
				default -> throw new IOException("There is no such request.");
			}
		} catch (IllegalArgumentException e) {
			throw new IOException(e.getMessage(), e);
		}
		return sheet;
	}

	Plan plan(String folder, Ask ask) throws IOException {
		var sheet = changed(known(folder), ask);
		return new Plan(sheet.shown(), sheet.hash());
	}

	/** @param shown the hash of the plan the user has seen */
	synchronized void apply(String folder, Ask ask, String shown) throws IOException {
		Path root = known(folder);
		var sheet = changed(root, ask);
		if (!sheet.hash().equals(shown)) throw new IOException("The files have changed in the meantime. Look at the changes again.");
		Sheet.write(root, sheet.changes());
		last.put(folder, sheet.changes());
	}

	synchronized void undo(String folder) throws IOException {
		Path root = known(folder);
		var changes = last.get(folder);
		if (changes == null) throw new IOException("There is nothing to undo.");
		if (!Sheet.stands(root, changes)) throw new IOException("The files have changed since. Undo it in your editor.");
		Sheet.write(root, changes.stream().map(change -> new Sheet.Change(change.path(), change.after(), change.before())).toList());
		last.remove(folder);
	}

	/** Every folder with a plugin.yml in its resources. */
	static List<Module> modules(Path root) throws IOException {
		var found = new ArrayList<Module>();
		if (!Files.isDirectory(root)) throw new IOException("There is no such folder: " + root);
		Files.walkFileTree(root, Set.of(), 4, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) throws IOException {
				String name = String.valueOf(folder.getFileName());
				if (!folder.equals(root) && (name.startsWith(".") || SKIPPED.contains(name))) return FileVisitResult.SKIP_SUBTREE;
				Path resources = folder.resolve("src/main/resources");
				String described = Files.exists(resources.resolve("paper-plugin.yml")) ? "paper-plugin.yml" : "plugin.yml";
				if (!Files.exists(resources.resolve(described))) return FileVisitResult.CONTINUE;
				String build = Files.exists(folder.resolve("build.gradle.kts")) ? "build.gradle.kts" : "build.gradle";
				String path = root.relativize(folder).toString().replace('\\', '/'), lead = path.isEmpty() ? "" : path + "/", main = null;
				String named = text(yaml(new Sheet(root).read(lead + "src/main/resources/" + described)).get("main")).replace('.', '/');
				if (!named.isEmpty()) for (String file : List.of("src/main/java/" + named + ".java", "src/main/kotlin/" + named + ".kt")) if (Files.exists(folder.resolve(file))) main = lead + file;
				String gradle = gradle(root, lead + build), version = minecraft(gradle);
				var java = TOOLCHAIN.matcher(gradle);
				int needs = java.find() ? Integer.parseInt(java.group(1) != null ? java.group(1) : java.group(2) != null ? java.group(2) : java.group(3)) : version == null ? 21 : Libraries.java(version);
				found.add(new Module(path, lead + build, lead + "src/main/resources", described, main, needs));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }
		});
		return found;
	}

	/** The Gradle files a module follows, its own first. */
	private static String gradle(Path root, String build) throws IOException {
		var sheet = new Sheet(root);
		var all = new StringBuilder();
		for (String file : new java.util.LinkedHashSet<>(List.of(build, "build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle"))) {
			String text = file.isEmpty() ? null : sheet.read(file);
			if (text != null) all.append(text).append('\n');
		}
		return all.toString();
	}

	private static String minecraft(String gradle) {
		var api = API.matcher(gradle);
		return !api.find() ? null : api.group(1) != null ? api.group(1) : api.group(2);
	}

	/** The package of the main class. */
	private static String home(Sheet sheet, Module module) throws IOException {
		String main = text(yaml(sheet.read(module.resources + "/" + module.described)).get("main"));
		return main.contains(".") ? main.substring(0, main.lastIndexOf('.')) : main;
	}

	/** Where the project has the classes of LRF, from what its own code imports. @return empty when it does not use LRF */
	private static Map<String, String> lrf(Path root, Module module) throws IOException {
		var names = new HashMap<String, String>();
		Path code = root.resolve(module.path).resolve("src/main/java");
		if (!Files.isDirectory(code)) return names;
		var imported = Pattern.compile("(?m)^import ([\\w.]+\\.(?:lrf|framework|LazberryRegistryFramework|plugin)(?:\\.annotation)?\\.(" + String.join("|", LRF_NAMES) + "));");
		boolean boots = false;
		try (var files = Files.walk(code)) {
			for (Path file : (Iterable<Path>) files.filter(one -> one.toString().endsWith(".java"))::iterator) {
				String text = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8);
				if (text.contains("org.lazberry.lrf.LazberryRegistryFramework")) boots = true;
				for (var found : imported.matcher(text).results().toList()) names.putIfAbsent(found.group(2), found.group(1));
				if (names.size() == LRF_NAMES.size()) break;
			}
		}
		if (names.values().stream().anyMatch(name -> name.startsWith("org.lazberry.lrf."))) boots = true;
		if (boots) Starter.LRF.forEach(names::putIfAbsent);
		else if (!names.containsKey("Components") || !names.containsKey("Inject")) return Map.of();
		// A copy of the framework inside of a project may hand its tasks another class than JavaPlugin.
		Path tasks = names.containsKey("Tasks") ? code.resolve(names.get("Tasks").replace('.', '/') + ".java") : null;
		if (tasks != null && Files.exists(tasks)) {
			String text = Files.readString(tasks);
			var given = Pattern.compile("startTask\\((?:@\\w+ )*(\\w+) \\w+\\)").matcher(text);
			if (given.find()) {
				var full = Pattern.compile("(?m)^import ([\\w.]+\\." + given.group(1) + ");").matcher(text);
				names.put("plugin", full.find() ? full.group(1) : names.get("Tasks").replaceFirst("\\w+$", given.group(1)));
			}
		}
		return names;
	}

	static void add(Sheet sheet, Module module, Libraries.Library library, boolean optional, String home, Libraries libraries) throws IOException {
		String at = library.at() + ":" + libraries.newest(library, module.java);
		if (library.id().equals("lombok")) {
			depend(sheet, module, "compileOnly(\"" + at + "\")", at, null);
			String build = sheet.read(module.build);
			sheet.write(module.build, Edit.last(build, Edit.block(build, "dependencies"), "annotationProcessor(\"" + at + "\")"));
		} else if (library.plugin() == null) bundle(sheet, module, at, library.inside(), library.alone(), home, libraries);
		else {
			depend(sheet, module, "compileOnly(\"" + at + "\")" + (library.alone() ? module.build.endsWith(".kts") ? " { isTransitive = false }" : " { transitive = false }" : ""), at, library.repository());
			if (!module.described.equals("plugin.yml")) throw new IOException("In a paper-plugin.yml the app cannot add plugins yet. Add " + library.plugin() + " to its dependencies by hand.");
			String file = module.resources + "/plugin.yml", yml = sheet.read(file);
			if (!names(yaml(yml).get("depend")).contains(library.plugin()) && !names(yaml(yml).get("softdepend")).contains(library.plugin())) sheet.write(file, Edit.list(yml, optional ? "softdepend" : "depend", library.plugin()));
		}
	}

	/** Adds a library that goes into the JAR, under a name of its own so that two plugins can bring different versions. @param inside its package, or null when it is not known */
	static void bundle(Sheet sheet, Module module, String at, String inside, boolean alone, String home, Libraries libraries) throws IOException {
		// Paper brings Gson and SLF4J and insists on its own version of Gson, so a second one fails the build or silences the log.
		String rest = module.build.endsWith(".kts") ? alone ? " { isTransitive = false }" : " { exclude(group = \"com.google.code.gson\"); exclude(group = \"org.slf4j\") }" : alone ? " { transitive = false }" : " { exclude group: 'com.google.code.gson'; exclude group: 'org.slf4j' }";
		depend(sheet, module, "implementation(\"" + at + "\")" + rest, at, null);
		String build = sheet.read(module.build);
		boolean kotlin = module.build.endsWith(".kts");
		var there = SHADOW.matcher(build);
		String shadow = there.find() ? there.group(1) : null;
		if (shadow == null) {
			int[] plugins = Edit.block(build, "plugins");
			if (plugins == null) throw new IOException("This library goes into the JAR with the Shadow plugin, but " + module.build + " has no plugins block to add it to.");
			String above = "";
			for (String file : List.of("build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle")) if (!file.equals(module.build) && sheet.read(file) != null) above += sheet.read(file);
			var known = SHADOW.matcher(above); // Gradle wants the version in one place only
			shadow = known.find() ? known.group(1) : "com.gradleup.shadow";
			build = Edit.last(build, plugins, known.hasMatch() ? "id(\"" + shadow + "\")" : "id(\"com.gradleup.shadow\") version \"" + libraries.newest(Libraries.SHADOW, 17) + "\"");
		}
		// The Shadow plugins before this one fail on some classes as soon as anything is renamed.
		// outside the package of the plugin, where LRF would look through the library for classes of the plugin
		String rename = inside == null || !shadow.equals("com.gradleup.shadow") && !build.contains("relocate(") ? null : "relocate(\"" + inside + "\", \"libs." + home + "." + inside.substring(inside.lastIndexOf('.') + 1) + "\")";
		int[] task = Edit.anywhere(build, "shadowJar");
		if (task != null) build = rename == null ? build : Edit.last(build, task, rename);
		else {
			build = Edit.append(build, kotlin ? """
					// The libraries go into the plugin's JAR, under names of their own.
					tasks.jar {
					    archiveClassifier = "plain"
					}

					tasks.shadowJar {
					    archiveClassifier = ""
					    RENAME
					}

					tasks.assemble {
					    dependsOn(tasks.shadowJar)
					}
					""".replace("    RENAME\n", rename == null ? "" : "    " + rename + "\n") : """
					// The libraries go into the plugin's JAR, under names of their own.
					jar {
					    archiveClassifier = 'plain'
					}

					shadowJar {
					    archiveClassifier = ''
					    RENAME
					}

					assemble.dependsOn shadowJar
					""".replace("    RENAME\n", rename == null ? "" : "    " + rename + "\n"), true);
		}
		sheet.write(module.build, build);
	}

	/** @param repository null when it is on Maven Central */
	private static void depend(Sheet sheet, Module module, String line, String at, String repository) throws IOException {
		String build = sheet.read(module.build);
		if (build == null) throw new IOException("There is no " + module.build + " in this project.");
		String name = at.substring(0, at.lastIndexOf(':'));
		if (build.contains(name + ":") || build.contains(name + "\"")) throw new IOException(name + " is in this project already.");
		int[] block = Edit.block(build, "dependencies");
		sheet.write(module.build, block == null ? Edit.append(build, "dependencies {\n" + Edit.indent(build) + line + "\n}", true) : Edit.last(build, block, line));
		source(sheet, module, repository);
	}

	/** Adds where a library is published, in the place where the project already has such addresses. */
	private static void source(Sheet sheet, Module module, String repository) throws IOException {
		var files = new java.util.LinkedHashSet<>(List.of(module.build, "settings.gradle.kts", "settings.gradle", "build.gradle.kts", "build.gradle"));
		for (String file : files) {
			String text = sheet.read(file);
			if (text != null && (repository == null ? text.contains("mavenCentral()") : text.contains(repository.replaceAll("/$", "")))) return;
		}
		for (String file : List.of(module.build, "settings.gradle.kts", "settings.gradle")) {
			String text = sheet.read(file);
			if (text == null) continue;
			int[] block = file.equals(module.build) ? Edit.block(text, "repositories") : null;
			if (!file.equals(module.build)) {
				int[] managed = Edit.block(text, "dependencyResolutionManagement");
				if (managed != null) block = Edit.block(text, managed, "repositories");
			}
			if (block == null) continue;
			sheet.write(file, Edit.last(text, block, address(file, repository)));
			return;
		}
		String build = sheet.read(module.build), step = Edit.indent(build);
		sheet.write(module.build, Edit.append(build, "repositories {\n" + step + address(module.build, repository) + "\n}", true));
	}

	private static String address(String file, String repository) { return repository == null ? "mavenCentral()" : file.endsWith(".kts") ? "maven(\"" + repository + "\")" : "maven { url = '" + repository + "' }"; }

	private static void drop(Sheet sheet, Module module, String at) throws IOException {
		String build = sheet.read(module.build);
		var text = new StringBuilder(build == null ? "" : build);
		var lines = DEPENDENCY.matcher(text.toString()).results().filter(found -> found.group(2).equals(at)).toList();
		if (lines.isEmpty()) throw new IOException("There is no such record.");
		for (var line : lines.reversed()) text.delete(line.start(), Math.min(text.length(), line.end() + 1));
		String after = text.toString();
		var library = Libraries.ALL.stream().filter(one -> one.at().equalsIgnoreCase(at)).findFirst().orElse(null);
		if (library != null && library.inside() != null) after = after.replaceAll("(?m)^[ \\t]*relocate\\([\"']" + Pattern.quote(library.inside()) + "[\"'][^\\n]*\\n", "");
		sheet.write(module.build, after);
		if (library == null || library.plugin() == null || !module.described.equals("plugin.yml")) return;
		String file = module.resources + "/plugin.yml";
		sheet.write(file, Edit.unlist(Edit.unlist(sheet.read(file), "depend", library.plugin()), "softdepend", library.plugin()));
	}

	private static Map<?, ?> yaml(String text) throws IOException {
		try {
			// Gradle fills places like @version@ in later, which YAML does not take without quotes.
			return new Yaml(new SafeConstructor(new LoaderOptions())).load(text.replaceAll("(?m)^(\\w+:[ \\t]*)([@$%][^\\r\\n]*)$", "$1'$2'")) instanceof Map<?, ?> map ? map : Map.of();
		} catch (YAMLException e) {
			throw new IOException("The plugin.yml of this project cannot be read:\n" + e.getMessage(), e);
		}
	}

	private static String text(Object value) { return value == null ? "" : value.toString(); }

	private static List<String> names(Object list) { return list instanceof Collection<?> all ? all.stream().map(String::valueOf).toList() : list == null ? List.of() : List.of(list.toString()); }
}
