package org.lazberry.rehearsal.app;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Classes that most plugins start with, for plain Paper and for LRF, which finds and registers them by itself. */
final class Code {
	/** @param kind command, listener, task or config; @param name of the class; @param detail the command, the event or the seconds */
	record Piece(String kind, String name, String detail) {}

	/**
	 * Where the class goes.
	 * @param sources the folder of its package; @param resources the folder with the plugin.yml
	 * @param main the file of the main class; @param lrf the full names of the LRF classes the project uses, or null
	 * @param task the full name of what LRF hands to a task
	 */
	record Spot(String sources, String resources, String describedBy, String packageName, String main, Map<String, String> lrf, String task) {}

	private record Event(String type, String body) {}

	private static final Map<String, Event> EVENTS = new LinkedHashMap<>();
	static {
		EVENTS.put("join", new Event("org.bukkit.event.player.PlayerJoinEvent", "event.getPlayer().sendMessage(\"Welcome!\");"));
		EVENTS.put("quit", new Event("org.bukkit.event.player.PlayerQuitEvent", "// event.getPlayer() is leaving"));
		EVENTS.put("chat", new Event("io.papermc.paper.event.player.AsyncChatEvent", "// event.getPlayer() wrote event.message(). This does not run on the main thread"));
		EVENTS.put("click", new Event("org.bukkit.event.player.PlayerInteractEvent", "// event.getPlayer() clicked event.getClickedBlock(), which is null in the air"));
		EVENTS.put("break", new Event("org.bukkit.event.block.BlockBreakEvent", "// event.getPlayer() breaks event.getBlock()"));
		EVENTS.put("place", new Event("org.bukkit.event.block.BlockPlaceEvent", "// event.getPlayer() places event.getBlock()"));
		EVENTS.put("damage", new Event("org.bukkit.event.entity.EntityDamageByEntityEvent", "// event.getDamager() hits event.getEntity()"));
		EVENTS.put("death", new Event("org.bukkit.event.entity.PlayerDeathEvent", "// event.getPlayer() died"));
		EVENTS.put("window", new Event("org.bukkit.event.inventory.InventoryClickEvent", "// event.getWhoClicked() clicked event.getCurrentItem()"));
	}

	static void add(Sheet sheet, Spot spot, Piece piece) throws IOException {
		if (piece.name == null || !Starter.isName(piece.name)) throw new IOException("A class name starts with a capital letter and has only English letters and numbers.");
		String file = spot.sources + "/" + piece.name + ".java";
		if (sheet.read(file) != null) throw new IOException(piece.name + ".java is there already.");
		String main = spot.main == null ? null : sheet.read(spot.main), detail = piece.detail == null ? "" : piece.detail.strip();
		String text = switch (piece.kind) {
			case "command" -> {
				// Bukkit cuts a command at the first space, and a colon belongs to the plugin's name.
				if (!detail.matches("[\\p{L}\\d_-]{1,32}")) throw new IOException("A command has only letters, numbers, _ and -.");
				if (!spot.describedBy.equals("plugin.yml")) throw new IOException("Plugins with a paper-plugin.yml register their commands in another way, which the app cannot write yet.");
				String yml = spot.resources + "/plugin.yml", now = sheet.read(yml);
				if (now.matches("(?s).*\\n[ \\t]+['\"]?" + java.util.regex.Pattern.quote(detail) + "['\"]?:.*")) throw new IOException("The command /" + detail + " is in plugin.yml already.");
				sheet.write(yml, Edit.entry(now, "commands", detail, "description: " + piece.name, "usage: /" + detail));
				if (spot.lrf == null) main = main(main, false, "getServer().getPluginCommand(\"" + detail + "\").setExecutor(new " + piece.name + "());");
				yield COMMAND.replace("COMMAND", detail);
			}
			case "listener" -> {
				var event = EVENTS.get(detail);
				if (event == null) throw new IOException("There is no such record.");
				if (spot.lrf == null) main = main(main, false, "getServer().getPluginManager().registerEvents(new " + piece.name + "(), this);");
				String type = event.type.substring(event.type.lastIndexOf('.') + 1);
				yield LISTENER.replace("FULLEVENT", event.type).replace("METHOD", "on" + type.replaceAll("^Player|^Async|Event$", "").replace("ByEntity", "")).replace("EVENT", type).replace("BODY", event.body);
			}
			case "task" -> {
				if (!detail.matches("[1-9]\\d{0,5}")) throw new IOException("Give the seconds between two runs, from 1 to 999999.");
				if (spot.lrf == null) main = main(main, false, "getServer().getScheduler().runTaskTimer(this, new " + piece.name + "(), 20L, 20L * " + detail + ");");
				yield (spot.lrf == null ? TASK : LRF_TASK.replace("FULLPLUGIN", spot.task).replace("PLUGIN", spot.task.substring(spot.task.lastIndexOf('.') + 1))).replace("SECONDS", detail);
			}
			case "config" -> {
				String yml = spot.resources + "/config.yml", now = sheet.read(yml), key = Character.toLowerCase(piece.name.charAt(0)) + piece.name.substring(1);
				if (now != null && now.matches("(?s)(.*\\n)?" + key + ":.*")) throw new IOException("config.yml has a part \"" + key + "\" already.");
				sheet.write(yml, Edit.append(now == null ? "" : now, key + ":\n  greeting: Hello\n  limit: 10", false));
				// A class that extends LRF has no onEnable of its own, and LRF puts out config.yml itself.
				boolean done = main != null && (main.contains("saveDefaultConfig") || spot.lrf != null && main.contains("extends LazberryRegistryFramework"));
				if (!done) main = main(main, true, "saveDefaultConfig();");
				if (spot.lrf == null) main = main(main, false, "getLogger().info(" + piece.name + ".read(getConfig()).greeting());");
				yield (spot.lrf == null ? CONFIG : LRF_CONFIG).replace("KEY", key);
			}
			default -> throw new IOException("There is no such request.");
		};
		if (spot.lrf != null) text = framed(text, piece.kind, detail, spot.lrf);
		text = "package " + spot.packageName + ";\n\n" + text.replace("NAME", piece.name);
		if (main != null) sheet.write(spot.main, main);
		String step = main == null ? "\t" : Edit.indent(main);
		sheet.write(file, text.replace("\t", step));
	}

	/** Makes a plain class one that LRF finds. */
	private static String framed(String text, String kind, String detail, Map<String, String> lrf) throws IOException {
		var used = switch (kind) {
			case "command" -> java.util.List.of("Commands", "Components");
			case "listener" -> java.util.List.of("Components");
			case "task" -> java.util.List.of("Components", "Task", "Tasks");
			default -> java.util.List.of("Components", "ConfigValue", "Inject");
		};
		var imports = new StringBuilder();
		for (String name : used) {
			if (!lrf.containsKey(name)) throw new IOException("This project does not use " + name + " of LRF anywhere yet, so the app does not know where it is.");
			imports.append("import ").append(lrf.get(name)).append(";\n");
		}
		text = text.replaceFirst("(?m)^public (final )?class", "@Components\n" + (kind.equals("command") ? "@Commands(command = \"" + detail + "\")\n" : kind.equals("task") ? "@Task\n" : "") + "public class");
		int last = text.lastIndexOf("\nimport ", text.indexOf("\n@Components")), java = text.indexOf("\nimport java.");
		int at = java > 0 ? text.lastIndexOf(";\n", java) + 2 : last < 0 && !text.startsWith("import ") ? 0 : text.indexOf('\n', last + 1) + 1;
		return text.substring(0, at) + imports + (at == 0 ? "\n" : "") + text.substring(at);
	}

	private static String main(String text, boolean first, String line) throws IOException {
		if (text == null) throw new IOException("The app can only add code to a project whose main class is written in Java.");
		int[] body = Edit.method(text, "onEnable");
		if (body == null) throw new IOException("The main class has no onEnable of its own. Add one, or add this line yourself: " + line);
		return first ? Edit.first(text, body, line) : Edit.last(text, body, line);
	}

	private static final String COMMAND = """
			import org.bukkit.command.Command;
			import org.bukkit.command.CommandExecutor;
			import org.bukkit.command.CommandSender;
			import org.bukkit.command.TabCompleter;
			import org.bukkit.entity.Player;

			import java.util.List;

			public final class NAME implements CommandExecutor, TabCompleter {
				@Override
				public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
					if (!(sender instanceof Player player)) {
						sender.sendMessage("Only players can use this command.");
						return true;
					}
					player.sendMessage("/COMMAND works.");
					return true;
				}

				@Override
				public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
					return List.of();
				}
			}
			""", LISTENER = """
			import org.bukkit.event.EventHandler;
			import org.bukkit.event.Listener;
			import FULLEVENT;

			public final class NAME implements Listener {
				@EventHandler
				public void METHOD(EVENT event) {
					BODY
				}
			}
			""", TASK = """
			/** Runs every SECONDS seconds on the main thread. */
			public final class NAME implements Runnable {
				@Override
				public void run() {
					// What happens every time
				}
			}
			""", LRF_TASK = """
			import org.bukkit.scheduler.BukkitTask;
			import FULLPLUGIN;

			/** Runs every SECONDS seconds on the main thread. */
			public final class NAME implements Tasks {
				private BukkitTask task;

				@Override
				public void startTask(PLUGIN plugin) {
					task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::run, 20L, 20L * SECONDS);
				}

				@Override
				public void stopTask() {
					if (task != null) task.cancel();
				}

				private void run() {
					// What happens every time
				}
			}
			""", CONFIG = """
			import org.bukkit.configuration.file.FileConfiguration;

			/** The values below "KEY" in config.yml. */
			public record NAME(String greeting, int limit) {
				public static NAME read(FileConfiguration config) {
					return new NAME(config.getString("KEY.greeting", "Hello"), config.getInt("KEY.limit", 10));
				}
			}
			""", LRF_CONFIG = """
			/** The values below "KEY" in config.yml. */
			public final class NAME {
				private final String greeting;
				private final int limit;

				@Inject
				public NAME(@ConfigValue(path = "KEY.greeting") String greeting, @ConfigValue(path = "KEY.limit") int limit) {
					this.greeting = greeting;
					this.limit = limit;
				}

				public String greeting() { return greeting; }

				public int limit() { return limit; }
			}
			""";

	private Code() {}
}
