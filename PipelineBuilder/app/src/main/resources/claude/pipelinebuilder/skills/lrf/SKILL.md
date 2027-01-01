---
name: lrf
description: Write code for a Paper plugin that uses LRF (Lazberry Registry Framework, package org.lazberry.lrf). Use before writing or changing any class in such a project.
---

# LRF

LRF finds the classes of a plugin, makes one object of each, puts what they need into their constructors, and registers listeners, commands and tasks. @LRF@

Two versions exist. This guide is for the package `org.lazberry.lrf`. A project that imports `Framework.…` has the other one, with other annotations (`@Component`, `@ConfigObject`, `@Schedule`, `@Async`): follow the README of that one instead. Never mix them.

## Classes

The annotations are in `org.lazberry.lrf.annotation`. Everything else is in `org.lazberry.lrf`: `Initiator`, `InitiatePriority`, `Tasks`, `ServerType`, `ConditionalRegistry`, `LazberryRegistryFramework`.

```java
@Components
public final class CoinManager implements Initiator {
	private final JavaPlugin plugin;
	private final int start;

	@Inject
	public CoinManager(JavaPlugin plugin, @ConfigValue(path = "coins.start") int start) {
		this.plugin = plugin;
		this.start = start;
	}

	@Override
	@Priority(InitiatePriority.FAST)
	public void init() {
		plugin.getSLF4JLogger().info("Everyone starts with {} coins", start);
	}

	@Override
	public void close() {
		// save
	}
}
```

```java
@Listeners
public final class JoinListener implements Listener {
	private final CoinManager coins;

	@Inject
	public JoinListener(CoinManager coins) { this.coins = coins; }

	@EventHandler
	public void onJoin(PlayerJoinEvent event) { /* … */ }
}
```

```java
@Commands(command = "coins", aliases = {"money"})
public final class CoinsCommand implements CommandExecutor, TabCompleter { /* @Inject constructor, onCommand, onTabComplete */ }
```

```java
@Task
public final class SaveTask implements Tasks {
	private BukkitTask task;

	@Override
	public void startTask(JavaPlugin plugin) { task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::run, 20L, 20L * 60); }

	@Override
	public void stopTask() { if (task != null) task.cancel(); }

	private void run() { /* … */ }
}
```

| For | Use |
|---|---|
| a class LRF should make | `@Components`, or any class with an `@Inject` constructor |
| a class it must leave alone | `@ConsumableClass`: data, records, windows made per player |
| only on some servers | `@Components.Include(type = …)`, `@Components.Exclude(type = …)`, `@Conditional(MyCondition.class)` |
| start and end | `Initiator`; the order is `FAST`, `AVERAGE`, `SLOW`, `DELAYED`, for `close()` too |
| something LRF cannot make | `LazberryRegistryFramework.registerExternalBean(Type.class, object)` before `boot` in `onEnable` |

## What goes wrong

- **LRF never stops the plugin.** When a class cannot be made, it writes an error with `[LRF]` to the console and goes on, and the plugin still counts as enabled. A rehearsal lists these in `newProblems`: read them before you call it good.
- **A command that is missing in `plugin.yml` is skipped without a word.** Add classes with `change_project`, which writes both.
- **A missing `@ConfigValue` path** stops that class when the parameter is an `int`, `double`, `boolean` and so on. Objects become `null`. Put every path in the `config.yml` of the plugin, and call `saveDefaultConfig()` before `boot`.
- **Plain values need `@ConfigValue`.** Without it LRF tries to make a `String` or an `int` as if it were a class.
- **Ask for the class, not its interface.** An interface only works when the class behind it was made already.
- **No circles:** if two classes need each other, move what they share to a third.
- **Only top-level classes** in the package of the main class or below are found.
- **Do not register by hand** what LRF registers: no `registerEvents` or `setExecutor` for its classes, or events run twice.
- **Listeners, commands and tasks start after every `init()`.**
- **LRF must be inside the JAR under another name** (`relocate("org.lazberry.lrf", …)`), because it keeps static state. Projects made with `new_project` do this already.
