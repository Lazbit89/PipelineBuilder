---
name: lrf
description: Write code for a Paper or Velocity plugin that uses LRF (Lazberry Registry Framework, package org.lazberry.lrf). Use before writing or changing any class in such a project.
---

# LRF

LRF finds the classes of a plugin, makes one object of each, puts what they need into their constructors, and registers listeners, commands and repeated work. It also brings a database, Redis, server transfer and many utilities: look here before you write a helper of your own. @LRF@

This guide is for version 2 of the package `org.lazberry.lrf`. A project that imports `Framework.…` or `org.lazberry.xmaslegacy.…` has another framework, with other rules: follow the code around you there. Never mix them.

## Main class

```java
public final class CoinsPlugin extends LazberryRegistryFramework {}
```

That is all it needs: LRF starts and stops by itself. `onEnable` and `onDisable` are final. Override these only when there is something to do:

| Method | Runs |
|---|---|
| `onLrfLoad()` | before LRF makes any class: the place for `registerExternalBean` |
| `onLrfEnable()` | after every class is made and registered |
| `onLrfDisable()` | before LRF closes the classes |

This is new in LRF 2.1, `Menu` and `PlayerStore` in 2.2: look at the version in the build file. A main class that extends `JavaPlugin` and calls `LazberryRegistryFramework.boot(this, Main.class)` in `onEnable` and `cleanUp(this, Main.class)` in `onDisable` works as well: leave it as it is.

## Classes

Annotations are in `org.lazberry.lrf.annotation`, utilities in `org.lazberry.lrf.util`, `Database` in `org.lazberry.lrf.sql`, `Redis`, `Network` and `Transfer` in `org.lazberry.lrf.redis`. Everything else is in `org.lazberry.lrf`.

```java
@Components
public final class CoinManager implements Initiator {
	private final int start;

	public CoinManager(JavaPlugin plugin, @ConfigValue(path = "coins.start", def = "100") int start) { this.start = start; }

	@Override
	public void init() { /* every class is made by now */ }

	@Override
	public void close() { /* save */ }

	@Schedule(period = 20 * 60)
	private void everyMinute() { /* on the server thread; async = true for another one */ }
}
```

```java
@Listeners
public final class JoinListener implements Listener {
	private final CoinManager coins;

	public JoinListener(CoinManager coins) { this.coins = coins; }

	@EventHandler
	public void onJoin(PlayerJoinEvent event) { InfoUtils.info(event.getPlayer(), "&aHello {}", event.getPlayer().getName()); }
}
```

```java
@Commands(command = "coins", aliases = "money", description = "Coins")
public final class CoinsCommand extends CommandGroup { // players only; args[0] is the part. Or implement CommandExecutor
	public CoinsCommand(CoinManager coins) {
		add("show", (player, args) -> { /* … */ });
		add("give", "myplugin.admin.give", new GiveCoins(coins)); // a SubCommand, which can also complete(player, args)
	}
}
```

| For | Use |
|---|---|
| a class LRF should make | `@Components`. `@Listeners`, `@Commands` or `@Task` alone is enough too |
| a class it must leave alone | `@ConsumableClass`: data, records, windows made per player |
| several constructors | `@Inject` on the one to use. With one constructor it is not needed |
| an interface | LRF never injects one: ask for the class itself. All classes that implement it: `DependencyContainer.getBeans(Type.class)` in `init()` |
| repeated work | `@Schedule(period, delay, async)` in ticks. `@Task` with `Tasks` only to start and stop by hand |
| order | rarely needed: a class starts after the ones in its constructor and stops before them. `@Priority(InitiatePriority.FAST)` on the class: first to start, last to stop |
| only on some servers | `@Components.Include(type = ServerType.LOBBY)` or `(server = "skyblock")`, `@Components.Exclude`; the name is `server-type` in config.yml, default `main` |
| only under a condition | `@Conditional(WithVault.class)`, a `ConditionalRegistry` |
| something LRF cannot make | `registerExternalBean(Type.class, object)` in `onLrfLoad()`, or before `boot` |
| the plugin in code LRF did not make | `LazberryRegistryFramework.plugin()` |

## Parts that turn on when a constructor asks for them

They need their library in the JAR (`change_project` adds it) and their place in `config.yml`.

- **`Database`** (HikariCP; `database.url`, `.user`, `.password`, `.connections`): `query(sql, row -> …, values…)`, `update(sql, values…)`, `async(() -> …)`, `connection()`. Values go through `?`, never into the text. During the game call it inside `async`; go back to the server thread before touching players or worlds.
- **`Redis`** (`redis.clients:jedis:8.0.2`; `redis.host`, `.port`, `.password`, `.prefix`): `client()`, `key(name)`, `publish`, `subscribe(channel, message -> …)`. Not on the server thread; subscribers run away from it.
- **`Network`**: `players()`, `players(server)`, `find(uuid)`, `broadcast(component, servers…)` over all servers. Each server needs its own `server-type`.
- **`Transfer`**: `send(uuid, server)` or `send(uuid, server, world, x, y, z)` gives a future with `SUCCESS`, `FAIL` or `NOT_FOUND`. A Velocity plugin must ask for `TransferHandler`.

## Utilities

- **Text:** `InfoUtils.info/warn/error(player, "&a… {}", value)` (chat with sound; tags inside values are shown as text), `ColorUtils.chat("&a…")`, `.minimessage`, `.gradient`, `TitleUtil.create`, `BadWords`, `KoreanTypewriter`
- **Screen:** `BoardUtils.show(player, title, lines)`, `BarCreator`, `Dialogs`, `BookUtils`, `GlowUtils`, `Vignette`, `FireworkCreator`
- **Items:** `ItemBuilder.of(material).name(…).lore(…).setTag("key", value).build()`, `KeyUtils.get(item, KeyUtils.get("key"), 0)`, `InventoryHelper` (give, has, remove, count), `InventorySerializer`
- **Windows:** `new Menu(rows, "&8Title").button(slot, item, click -> …).list(all, icon, (click, each) -> …).fill(item).open(player)`. No listener is needed, `list` makes its own pages (the last row is for the arrows) and `click.menu().refresh()` draws it again. Actions run one tick later, so they may open other windows. Players cannot lay items into a menu: for that, write an `InventoryHolder` and a listener yourself
- **Data of online players (experimental):** extend `PlayerStore<V>` with `load(player)` and `save(uuid, value)`, which run away from the server thread. `get(player)` is null until `onReady`. Let errors in `load` through: a new value in their place would be saved over the stored one. It does not wait for other servers
- **Files:** extend `AbstractDataSerializer<V>` with `read` and `write` for data in YAML; `ConfigBuilder`
- **Game:** `StunUtils`, `AtomicTimer` (countdown in seconds), `Axiom` (chance, randomRange, clamp, areas, `formatCompact`), `Perms.admin(player, "feature")`, `FloodgateUtils`
- **Code:** `ParseEnum.parse(Material.class, text)`, `Stopwatch.time(name, limitMillis, work)`, `CollectionHandler`, `Partition` (`matches(HashSet::new)`, `eachMatch(…).eachUnmatch(…)`), `IDGenerator`

Read the source of one before you use a method that is not named here.

## Velocity

`VelocityRegistryFramework.boot(this, proxy, logger, dataDirectory)` in `ProxyInitializeEvent`, `cleanUp()` in `ProxyShutdownEvent`. Listeners are classes with `@Subscribe` methods, commands implement `SimpleCommand`, repeated work is `@Schedule` only. `ProxyServer`, `Logger` and `Path` can be asked for. Most utilities are for Paper.

## What goes wrong

- **LRF never stops the plugin.** When a class cannot be made, it says why with `[LRF]`, ends with `Not everything works. Not made: …`, and the plugin still counts as enabled. Read `newProblems` of a rehearsal before you call it good.
- **A number or boolean that is missing in config.yml** keeps its class from being made unless it has `def`. Objects become `null`.
- **`@ConfigValue` is read once**, at the start. For a reload command read `plugin.getConfig()`.
- **No circles:** if two classes need each other, move what they share to a third.
- **Only top-level classes** in the package of the main class or below are found.
- **Do not register by hand** what LRF registers: no `registerEvents` or `setExecutor` for its classes, or events run twice. `plugin.yml` needs no commands and LRF puts out `config.yml`.
- **In a constructor** other classes may not have started yet: use them from `init()` on.
- **LRF must be inside the JAR under another name** (`relocate("org.lazberry.lrf", …)`), because it keeps static state. Projects made with `new_project` do this already.
