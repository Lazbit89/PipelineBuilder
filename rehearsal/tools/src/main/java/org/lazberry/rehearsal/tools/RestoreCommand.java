package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** /restore &lt;player&gt; [date] [time]: opens the saves of a player, online or not. Registered only while the tool is on. */
final class RestoreCommand extends ToolCommand {
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM-dd");

	private final PlayerRestore tool;

	RestoreCommand(PlayerRestore tool) {
		super("restore", "복구", "Takes a player back to an earlier state.", "/restore <player> [date] [time]", "servertools.restore");
		this.tool = tool;
	}

	@Override
	void run(Player viewer, String[] args) {
		try {
			if (args.length < 1 || args.length > 3) throw new IllegalArgumentException();
			tool.show(viewer, args[0], args.length == 1 ? Long.MAX_VALUE : When.until(args[1], args.length > 2 ? args[2] : null, LocalDate.now(When.ZONE)));
		} catch (IllegalArgumentException e) {
			Words.tell(viewer, "§cUsage: /restore <player> [date] [time] §7(for example /restore Steve 12-24 16:30)");
		}
	}

	@Override
	public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
		if (!testPermissionSilent(sender)) return List.of();
		Stream<String> all = switch (args.length) {
			case 1 -> Bukkit.getOnlinePlayers().stream().map(Player::getName);
			case 2 -> IntStream.rangeClosed(0, PlayerRestore.KEEP_DAYS).mapToObj(i -> LocalDate.now(When.ZONE).minusDays(i).format(DAY));
			case 3 -> IntStream.range(0, 24).mapToObj(hour -> "%02d:00".formatted(hour));
			default -> Stream.empty();
		};
		return all.filter(s -> s.toLowerCase().startsWith(args[args.length - 1].toLowerCase())).toList();
	}
}
