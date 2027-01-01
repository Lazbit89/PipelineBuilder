package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/** A command that exists only while its tool is on, for players with its permission. {@link Tools} tells the players of the change. */
abstract class ToolCommand extends Command {
	/** @param korean another name for the same command */
	ToolCommand(String name, String korean, String description, String usage, String permission) {
		super(name, description, usage, List.of(korean));
		setPermission(permission);
	}

	void add() {
		Bukkit.getCommandMap().register("servertools", this);
	}

	void remove() {
		var known = Bukkit.getCommandMap().getKnownCommands();
		var names = new java.util.ArrayList<>(getAliases()); // before unregister forgets them
		names.add(getName());
		for (String name : names) for (String key : List.of(name, "servertools:" + name)) if (known.get(key) == this) known.remove(key);
		unregister(Bukkit.getCommandMap());
	}

	@Override
	public final boolean execute(CommandSender sender, String label, String[] args) {
		if (!testPermission(sender)) return true;
		if (sender instanceof Player player) run(player, args);
		else Words.tell(sender, "Use this in the game.");
		return true;
	}

	abstract void run(Player player, String[] args);

	/** The names of those online for the first word, nothing after it. */
	@Override
	public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
		if (args.length != 1 || !testPermissionSilent(sender)) return List.of();
		return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(s -> s.toLowerCase().startsWith(args[0].toLowerCase())).toList();
	}
}
