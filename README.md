# PipelineBuilder

> An app for running Minecraft servers. Start and manage your servers, try a plugin on a cloned server first, deploy it only when it is safe, and go back when something breaks.

For Minecraft servers, the goal is to replace MCSManager.

This document is the baseline for development. What is not in here does not get built. To change the scope, change this document before the code.

**Status:** The app connects to a server computer over SSH, finds and registers the servers on it or makes new ones, starts and stops them, changes memory, port and `server.properties`, rehearses on the server you pick, and deploys a JAR that passed. When a deployed version breaks, it goes back to the previous JAR and settings by itself. Deploying has only been checked on test servers. Rehearsals work only for Paper and servers based on it, such as Purpur. A server started from the app can stay on meanwhile; one started elsewhere, such as in MCSManager, has to be stopped. Rehearsing with a cloned database works only for the one server written into `config.json` by hand. The other features do not exist yet.

## Who it is for

- **Core:** teams of 1 to 5 people who write their own plugins and run the servers too
- **Next:** freelance plugin developers, developers who publish or sell plugins, server owners who do not code
- **Not for:** small servers among friends, developers of ordinary apps and websites

The first one to test it on is the Paper server of XmasLegacy.

## The main flow

```text
build → dependency check → rehearsal → verdict → backup → deploy → restart → check that it works
                                                                                └ if not, automatic rollback
```

## Scope of 1.0

Supported: **a Linux server computer, the servers on it based on Paper (Paper, Purpur and others), Folia and Velocity, and Gradle projects.** You can register several server computers and several servers; the screen shows one computer at a time. Velocity and Folia get server management, files and backups only. Folia runs only plugins made for it, so rehearsals and admin tools do not work there.

| Feature | What it does |
|---|---|
| Build | Builds a Gradle project on your PC, and shows the real progress and the line of code that failed. The JAR goes straight to a rehearsal |
| Dependency check | When you pick a JAR to rehearse, reads `plugin.yml` and the like at once, and warns about missing plugins and Minecraft or Java versions that do not fit |
| Rehearsal | Runs the old and the new version under the same conditions on a clone of the server, and compares them |
| Verdict | Shows pass, caution or danger, based on new errors, disabled plugins, CPU, memory and TPS/MSPT |
| Deploy and rollback | Backs up, sends, restarts and checks. When it fails, goes back to the previous JAR and settings |
| Connecting a server computer | Connects to an SSH address from the app, and finds and registers the Minecraft servers there. Register several and pick one in the dashboard or the sidebar. A password is used once to register the SSH key, and never stored |
| Making a server | Makes a new Paper, Purpur, Folia or Velocity server in any folder of the server computer. Version, memory, port and features are picked on the screen. The JAR comes from the official addresses of PaperMC and Purpur, and its hash is checked |
| Managing servers | Start, stop, restart, console, status, and automatic restart after a crash |
| Files | Browse the folder of a server in the app, drop files from your PC to upload them, and download. Pick several to move, delete or download at once, and unpack ZIPs. Shows Linux permissions, changed by picking from a list. Text files are edited right there |
| Backups | Backs up servers automatically and restores them |
| Admin tools | Restoring players, watching performance, viewing and editing inventories, and managing who is online (kick, ban, limit what they can do). Turn on only what you need in the app. Tools that deal with players are used in the game |
| Logs | Live view, search, filters, a list of problems, repeated errors grouped, "don't warn again", a mark on errors that first appeared after this deploy, and a jump to the source line |

### Done when

1.0 is done when all of this works with the Paper server of XmasLegacy:

1. A good version goes all the way from the build to the check after the deploy.
2. A version broken on purpose is stopped in the rehearsal.
3. When something breaks after a deploy, the previous JAR and settings come back automatically.
4. A rehearsal has no effect at all on the real Redis, database, Discord or donation rewards.
5. Four servers (Main, wild, Lobby, Velocity) can be run for a week with MCSManager turned off.
6. In the game, a player can be restored to how they were at an earlier time, and that restore can be undone.

## Later versions

| Version | Contents |
|---|---|
| 1.1 | Access from a browser and a phone, more admin tools, a black box for deploys (ties errors and lag to the deploy history), more developer mode (built, see below), the AI connection (built, see below), managing servers on this PC (Windows), installing plugins that others depend on, checking marketplaces for updates |
| 1.2 | Publishing to marketplaces (looking at Modrinth and Hangar first), deploying to several servers at once, rehearsing and deploying Velocity plugins |
| 2.0 | A compatibility network (sharing rehearsal results of users who agreed), team features, payment |

### 1.1 Developer mode (built before 1.0)

- **New project:** takes a name and a package, and makes the Gradle setup, `plugin.yml`, main class and folders. Choose between plain Paper and LRF (LazberryRegistryFramework), and pick the code and libraries to start with.
- **Libraries:** add them from a list or by Maven address, and remove them. First shows how `build.gradle(.kts)` and `plugin.yml` will change, and applies it when you press the button.
- **Adding code:** makes and registers classes for commands, events, repeated work and config files. In an LRF project, it does so the LRF way.
- **Undo:** one button takes back the last thing the app changed.
- **Straight to a rehearsal:** for a project with one plugin, one button builds it and starts the rehearsal.

LRF is optional and is not merged into the app. For now it can only be chosen when the app finds the LRF folder on this PC.
The template uses LRF 2.2, and its main class extends `LazberryRegistryFramework`. Before others get it, LRF needs a license.

### 1.1 AI connection (built before 1.0)

An AI such as Claude Code on this PC uses the features of the app instead of SSH. It is turned on with the plug button at the bottom of the sidebar, and is off at first.

- **Does without asking:** reading the sorted list of problems and the logs, performance, files, settings, new projects, builds, rehearsals, console commands.
- **Does only when told to:** start, stop, restart, reload, deploy, roll back. The app refuses unless the request includes the words the user said.
- **Never gets:** players joining, their chat, commands and IPs, the `logs` folder of a server. Adding computers, making servers, deleting and restoring backups.
- Files the AI deletes are moved to `.deleted` in the folder of the server. The app keeps a list of what the AI did.
- The app makes a plugin for Claude Code in `~/.rehearsal/claude`. It holds the connection, the order of work and a guide to LRF. It contains a token, so it never goes into a repository.

## What we do not build

Servers for games other than Minecraft, server rental and billing, Docker management, Bluetooth transfer, finding nearby devices, Flutter, React Native, iOS, build credits

## Principles that always hold

1. **Never show anything fake.** Simulated success, made-up numbers and fixed texts are never shown as real results. What we do not know is shown as "could not check".
2. **Clones are isolated.** A rehearsal does not start when it could reach the real Redis, database, Discord or payment system.
3. **No deploy without a backup.** When the backup fails, the deploy stops.
4. **Say what a rollback cannot do.** The automatic rollback of a deploy does not bring back the database or the worlds. The app warns about this before the deploy.
5. **No changes behind your back.** Adding a dependency or changing Gradle is shown to the user and approved first. Files are checked for an official source and their hash.
6. **Keep secrets.** Passwords and tokens never end up in code, repositories or logs. When logs are sent outside, IPs and chat are hidden.
7. **Admin tools are a choice.** A tool that is off does nothing on the server. Unfinished tools do not appear on the screen.
8. **The app handles servers, the game handles players.** Anything about players, such as inventories or kicks, happens through commands and windows in the game. The app only has the switches.
9. **Input never goes into a command as it is.** Branch names, paths and the like are validated, and never put together into a shell string.

## Direction of the screen

- At the very top are two tabs, **Servers** and **Developer**.
  - **Servers:** what anyone can use without coding. The app opens with a dashboard of computers, and the sidebar is only for picking a computer and a server below it. What a server can do (console, rehearsal, settings and so on) is added as tabs inside it.
  - **Developer:** for those who write plugins. The sidebar lists projects, and inside a project, build, libraries and adding code are tabs. On screens that change files, what you pick on the left shows the changed code on the right at once. The built JAR goes to the rehearsal in the Servers tab.
- **The theme is a control tower.** The background is black with a very slight touch of red, and lines are 1px thin. No blue. Redstone red is only for power, the line to a running server, the chosen tab, the current step and switches that are on. Folders, charts and links are copper, and states use green, yellow and red together with an icon or a word. No decoration with gradients and glow.
- **Marks for selection and hover never jump.** They slide from the old place to the new one, and blur in the direction of movement the faster they go. Loading on buttons and the power switch is a single thin arc in one colour; loading on a screen is a skeleton shaped like what is about to appear. When it is done quickly, no skeleton is shown. The name of a server travels between its row on the dashboard and the title, so it is clear where you went.
- **No default browser dialogs.** What is hard to undo is asked in a window of the app, with cancel selected first. Results and failures appear as notices at the bottom right. What can be taken back safely (moving and renaming files, "don't warn again") is not asked twice but offers Undo in its notice.
- **A switch works at once, a checkbox waits for Save.** The two never look the same. Only while making something new are features picked with switches too.
- **Numbers run up to their value** when a screen opens, and from the old value to the new one after that. They always end on the real value. Times and versions do not run.
- Animations can be turned on and off in the app. Until you choose, the setting of the system counts.
- **What explains itself is only an icon** (power, restart, stop, the switch between Servers and Developer). The name appears on hover. A power button you cannot use now is hidden, not greyed out. Force stop appears to the left of the stop button you just pressed, not in its place.
- **The default language is English,** and Korean can be chosen. Texts on the screen are written in English in the code, with translations added to `ko.tsv`. Texts in the game follow the game language of each player. Server logs and the console are not translated.
- **The console** has the list of problems (warnings and errors grouped by kind) on the left and the log on the right. Clicking a problem goes to its place in the log. A button shows and hides the list, and the app remembers it. "Don't warn again" hides a warning, and folds the stack trace of an error into one line.
- The header above the content has two rows at most: the name of the server with start and stop in one, tabs and status in the other.
- The button to press next sits beside the text that explains it. A JAR dropped on any tab leads to a rehearsal.
- Whatever only some people need is a switch. The same list appears when making a server and in the settings tab of a server. The switch of a feature that does not exist yet is locked and says "coming soon".
- Progress is shown as nodes, step by step. After a good end they fold up and leave the space to the log and the result.
- On an error, the code slides to the left with the line highlighted, and the log is shown on the right.
- The server map shows only real servers and deployed versions.

## Not decided yet

- A screen in the app for the database each server uses in a rehearsal (for now it is set in a file, and without it the rehearsal runs with database connections blocked)
- The price (whether customers would pay has not been tested yet)

## Running the app

`./gradlew :app:exe` in `PipelineBuilder/` makes `app/build/exe/PipelineBuilder/PipelineBuilder.exe`. It uses Edge and ssh of Windows. Close the app before building: building over the open app damages it.

- **The app:** Java. The screen is web technology, and opens on this PC only.
- **Connecting a server computer:** in the "Connect a computer" window of the dashboard, enter the address, the user name, a password or a key file, and a display name (optional). A password is used once to register the public key of this PC on the server computer, and never stored. If this PC has no key, one is made then. Clicking another server computer connects to that one, and the game servers on the first keep running. You cannot switch during a rehearsal. It uses SSH keys, and asks you to confirm the fingerprint of a computer it has not seen before. The app uploads the engine and the new JAR. The server computer needs Java 21 or newer.
- **Settings on this PC:** in `~/.rehearsal/server.json` the app keeps the language, the chosen server computer and, for each one, `name`, `ssh` (user@address) and `folder` (the folder the app uses there, `rehearsal` by default).
- **Settings on the server computer:** the settings of a rehearsal are made from the registered start command. To clone the database as well, write the server and the database into `config.json` in that folder; `env.sh` passes the database password as an environment variable. Passwords never come to this PC.

## Design documents

They are in Korean.

- [Deploy rehearsal](docs/superpowers/specs/2026-12-31-rehearsal-design.md) (approved)
- [Deploy and automatic rollback](docs/superpowers/specs/2026-12-31-deploy-design.md) (approved, deploy and rollback done)
- [Server management and admin tools](docs/superpowers/specs/2026-12-31-server-tools-design.md) (approved, step 1 done)
- [AI connection](docs/superpowers/specs/2027-01-02-ai-connection-design.md) (approved, done)

## Folders

| Path | Contents |
|---|---|
| `PipelineBuilder/` | The code (Java 21). `guard` blocks connections, `probe` measures, `engine` clones, runs and judges, `helper` starts and stops servers on the server computer, `tools` is the plugin with the admin tools, and `app` is the window and the SSH connection. Check with `./gradlew test` |
| `design/` | Drafts of the screen |
| `docs/` | The plan and the design documents |
