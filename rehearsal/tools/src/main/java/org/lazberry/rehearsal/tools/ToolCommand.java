package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/** A command that exists only while its tool is on, for players with its permission. {@link Tools} tells the players of the change. */
abstract class ToolCommand extends Command {
	ToolCommand(String name, String description, String usage, String permission) {
		super(name, description, usage, List.of());
		setPermission(permission);
	}

	void add() {
		Bukkit.getCommandMap().register("servertools", this);
	}

	void remove() {
		var known = Bukkit.getCommandMap().getKnownCommands();
		for (String name : List.of(getName(), "servertools:" + getName())) if (known.get(name) == this) known.remove(name);
		unregister(Bukkit.getCommandMap());
	}

	@Override
	public final boolean execute(CommandSender sender, String label, String[] args) {
		if (!testPermission(sender)) return true;
		if (sender instanceof Player player) run(player, args);
		else sender.sendMessage("게임에 접속해서 써 주세요.");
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
