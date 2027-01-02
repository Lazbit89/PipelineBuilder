package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The files of a new plugin project. */
final class Starter {
	/** @param style paper or lrf; @param pieces the code it starts with; @param libraries their ids */
	record Order(String name, String packageName, String parent, String minecraft, String style, List<Code.Piece> pieces, List<String> libraries) {}

	static final Map<String, String> LRF = Map.of("Components", "org.lazberry.lrf.annotation.Components", "Commands", "org.lazberry.lrf.annotation.Commands", "Task", "org.lazberry.lrf.annotation.Task",
			"Inject", "org.lazberry.lrf.annotation.Inject", "ConfigValue", "org.lazberry.lrf.annotation.ConfigValue", "Tasks", "org.lazberry.lrf.Tasks");
	static final String PLUGIN = "org.bukkit.plugin.java.JavaPlugin";
	private static final Set<String> KEYWORDS = Set.of("abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if",
			"implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null", "_");

	static boolean isName(String name) { return name.matches("[A-Z][A-Za-z0-9]{0,59}"); }

	/** @param lrf the folder of LRF on this computer, or null */
	static Sheet plan(Order order, Libraries.Minecraft minecraft, Path lrf, Libraries libraries) throws IOException {
		if (order.name == null || !isName(order.name)) throw new IOException("A plugin name starts with a capital letter and has only English letters and numbers.");
		if (order.packageName == null || !order.packageName.matches("[a-z_][a-z0-9_]*(\\.[a-z_][a-z0-9_]*)+") || List.of(order.packageName.split("\\.")).stream().anyMatch(KEYWORDS::contains)) throw new IOException("A package looks like com.example.myplugin: small letters, with at least one dot.");
		boolean framed = "lrf".equals(order.style);
		if (framed && lrf == null) throw new IOException("LRF was not found on this computer.");

		String main = order.name.endsWith("Plugin") ? order.name : order.name + "Plugin", sources = "src/main/java/" + order.packageName.replace('.', '/'), resources = "src/main/resources";
		var sheet = new Sheet(null);
		sheet.write("settings.gradle.kts", (framed ? ALONG.replace("FOLDER", lrf.toString().replace('\\', '/')) : "") + "rootProject.name = \"" + order.name + "\"\n");
		sheet.write("build.gradle.kts", BUILD.replace("GROUP", order.packageName.substring(0, order.packageName.lastIndexOf('.'))).replace("API", minecraft.api()).replace("JAVA", String.valueOf(minecraft.java()))
				.replace("maven-public/\")\n", framed ? "maven-public/\")\n    maven(\"https://jitpack.io\")\n" : "maven-public/\")\n"));
		sheet.write(resources + "/plugin.yml", "name: " + order.name + "\nversion: '${version}'\nmain: " + order.packageName + "." + main + "\napi-version: '" + minecraft.version() + "'\n");
		String file = sources + "/" + main + ".java";
		sheet.write(file, "package " + order.packageName + ";\n\n" + (framed ? LRF_MAIN : MAIN).replace("NAME", main));
		var module = new Workshop.Module("", "build.gradle.kts", resources, "plugin.yml", file, minecraft.java());
		if (framed) Workshop.bundle(sheet, module, "com.github.lazberry89:LazberryRegistryFramework:v2.0.0", "org.lazberry.lrf", true, order.packageName, libraries);
		for (String id : order.libraries == null ? List.<String>of() : order.libraries) Workshop.add(sheet, module, Libraries.get(id), false, order.packageName, libraries);
		var spot = new Code.Spot(sources, resources, "plugin.yml", order.packageName, file, framed ? LRF : null, PLUGIN);
		for (var piece : order.pieces == null ? List.<Code.Piece>of() : order.pieces) Code.add(sheet, spot, piece);
		sheet.write(".gitignore", ".gradle/\n.idea/\nbuild/\nrun/\n*.iml\n");
		return sheet;
	}

	/** Makes it next to its place first, so a failure leaves nothing half done there. */
	static void make(Path folder, Sheet sheet) throws IOException {
		if (!free(folder)) throw new IOException("There is something in this folder already: " + folder);
		Files.createDirectories(folder.getParent());
		Path part = Files.createTempDirectory(folder.getParent(), ".new-project");
		try {
			Sheet.write(part, sheet.changes());
			Files.createDirectories(part.resolve("gradle/wrapper"));
			for (String name : List.of("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties"))
				try (InputStream in = Starter.class.getResourceAsStream("/wrapper/" + name.substring(name.lastIndexOf('/') + 1))) {
					Files.copy(in, part.resolve(name), StandardCopyOption.REPLACE_EXISTING);
				}
			part.resolve("gradlew").toFile().setExecutable(true);
			Files.deleteIfExists(folder); // empty, as seen above
			Files.move(part, folder);
		} catch (IOException e) {
			try (var all = Files.walk(part)) {
				for (Path one : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(one);
			} catch (IOException ignored) {
				// The reason it failed matters more.
			}
			throw e;
		}
	}

	static boolean free(Path folder) throws IOException {
		if (!Files.exists(folder)) return true;
		if (!Files.isDirectory(folder)) return false;
		try (var inside = Files.list(folder)) {
			return inside.findAny().isEmpty();
		}
	}

	private static final String ALONG = """
			// LRF is built along from its own folder. On a computer without that folder it comes from JitPack.
			file("FOLDER").takeIf { it.isDirectory }?.let { folder ->
			    includeBuild(folder) {
			        dependencySubstitution { substitute(module("com.github.lazberry89:LazberryRegistryFramework")).using(project(":")) }
			    }
			}

			""";

	private static final String BUILD = """
			plugins {
			    java
			}

			group = "GROUP"
			version = "1.0.0"

			repositories {
			    mavenCentral()
			    maven("https://repo.papermc.io/repository/maven-public/")
			}

			dependencies {
			    compileOnly("io.papermc.paper:paper-api:API")
			}

			java.toolchain.languageVersion = JavaLanguageVersion.of(JAVA)

			tasks.compileJava {
			    options.encoding = "UTF-8"
			}

			tasks.processResources {
			    filteringCharset = "UTF-8"
			    val version = project.version.toString()
			    inputs.property("version", version)
			    filesMatching("plugin.yml") { expand("version" to version) }
			}
			""", MAIN = """
			import org.bukkit.plugin.java.JavaPlugin;

			public final class NAME extends JavaPlugin {
				@Override
				public void onEnable() {
				}
			}
			""", LRF_MAIN = """
			import org.bukkit.plugin.java.JavaPlugin;
			import org.lazberry.lrf.LazberryRegistryFramework;

			public final class NAME extends JavaPlugin {
				@Override
				public void onEnable() {
					LazberryRegistryFramework.boot(this, NAME.class);
				}

				@Override
				public void onDisable() {
					LazberryRegistryFramework.cleanUp(this, NAME.class);
				}
			}
			""";

	private Starter() {}
}
