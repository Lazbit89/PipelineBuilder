package org.lazberry.rehearsal.tools;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** /복구 &lt;닉네임&gt; [날짜] [시각]: opens the saves of a player, online or not. Registered only while the tool is on. */
final class RestoreCommand extends Command {
	static final String PERMISSION = "servertools.restore";
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM-dd");

	private final PlayerRestore tool;

	RestoreCommand(PlayerRestore tool) {
		super("복구", "플레이어를 예전 상태로 되돌립니다.", "/복구 <닉네임> [날짜] [시각]", List.of());
		this.tool = tool;
		setPermission(PERMISSION);
	}

	void add() {
		Bukkit.getCommandMap().register("servertools", this);
		Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
	}

	void remove() {
		var known = Bukkit.getCommandMap().getKnownCommands();
		for (String name : List.of("복구", "servertools:복구")) if (known.get(name) == this) known.remove(name);
		unregister(Bukkit.getCommandMap());
		Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
	}

	@Override
	public boolean execute(CommandSender sender, String label, String[] args) {
		if (!testPermission(sender)) return true;
		if (!(sender instanceof Player viewer)) {
			sender.sendMessage("게임에 접속해서 써 주세요.");
			return true;
		}
		try {
			if (args.length < 1 || args.length > 3) throw new IllegalArgumentException();
			tool.show(viewer, args[0], args.length == 1 ? Long.MAX_VALUE : When.until(args[1], args.length > 2 ? args[2] : null, LocalDate.now(When.ZONE)));
		} catch (IllegalArgumentException e) {
			viewer.sendMessage("§c사용법: /복구 <닉네임> [날짜] [시각] §7(예: /복구 Steve 12-24 16시, /복구 Steve 12-24 16:30)");
		}
		return true;
	}

	@Override
	public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
		if (!testPermissionSilent(sender)) return List.of();
		Stream<String> all = switch (args.length) {
			case 1 -> Bukkit.getOnlinePlayers().stream().map(Player::getName);
			case 2 -> IntStream.rangeClosed(0, PlayerRestore.KEEP_DAYS).mapToObj(i -> LocalDate.now(When.ZONE).minusDays(i).format(DAY));
			case 3 -> IntStream.range(0, 24).mapToObj(hour -> hour + "시");
			default -> Stream.empty();
		};
		return all.filter(s -> s.toLowerCase().startsWith(args[args.length - 1].toLowerCase())).toList();
	}
}
