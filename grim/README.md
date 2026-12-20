# Grim module: GrimAC inside Sentrix

`sentrix-module-grim-embedded-<grimversion>.jar` runs [GrimAC](https://github.com/GrimAnticheat/Grim) inside
[Sentrix](https://github.com/toprakeker/sentrix-api). Put it into `plugins/Sentrix/modules/` and you do not need a
separate GrimAC plugin.

- `/plugins` shows only Sentrix. Grim is started by Sentrix, not by Paper.
- `/grim` (alerts, verbose, profile, history, reload and the rest) works like with the plugin. The command belongs to
  Sentrix, so the fallback label is `/sentrix:grim`.
- The `grim.*` permissions keep their names and defaults, so LuckPerms and op setups keep working. `grim.exempt` is off
  by default, ops are not exempt.
- Every Grim flag also counts toward the Sentrix suspicion score. When a player goes over the threshold, staff get an
  alert with Watch, Freeze, Mod check and Inventory buttons.
- If the GrimAC plugin is installed too, the built-in Grim stays off and the module only connects to the plugin (log
  line `The GrimAC plugin is installed ...`). Two Grims would check every player twice.

Needs **Sentrix 0.1.3 or newer** and Java 21. Grim itself supports what that Grim release supports. Boot-tested on
Paper 1.20.1, 1.20.4, 1.20.6, 1.21.1, 1.21.4, 1.21.8, 1.21.11, 26.1.2, 26.2 and 26.3 (1.20.x on Java 21), played with
bots for 11 minutes on Paper 1.21.11.

## Download

Releases: https://github.com/toprakeker/sentrix-modules/releases

| Release | GrimAC inside |
|---|---|
| [grim-0.1.4-grimac-2.3.75-509db82](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-0.1.4-grimac-2.3.75-509db82) | 2.3.75-509db82, the newest GrimAC release (built for Sentrix 0.1.4, with the 1.21+ fix) |
| [grim-0.1.4-grimac-2.3.75-62963a7](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-0.1.4-grimac-2.3.75-62963a7) | 2.3.75-62963a7 (built for Sentrix 0.1.4, with the 1.21+ fix) |
| [grim-0.1.4-grimac-2.3.75-f319e16](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-0.1.4-grimac-2.3.75-f319e16) | 2.3.75-f319e16 (built for Sentrix 0.1.4, old loader) |
| [grim-0.1.4-grimac-2.3.75-e457d55](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-0.1.4-grimac-2.3.75-e457d55) | 2.3.75-e457d55 (built for Sentrix 0.1.4, old loader) |
| [grim-2.3.75-f319e16](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-2.3.75-f319e16), [grim-2.3.75-e457d55](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-2.3.75-e457d55) | the same, built for Sentrix 0.1.3 (they also work on 0.1.4) |

**Use a build from 2026-12-20 or newer (509db82, 62963a7).** The older builds load Grim's classes without Paper's
plugin bytecode rewriting, so on Paper 1.21 and newer Grim throws `IncompatibleClassChangeError: Found interface
org.bukkit.inventory.InventoryView, but class was expected` over and over while players use inventories. The new
builds run Paper's own rewriting (`UnsafeValues#processClass`) on every Grim class, like Paper does for the GrimAC
plugin; the log shows `Grim classes go through Paper's plugin bytecode rewriting (api-version 1.13), like the GrimAC
plugin.` The older releases stay up for reference.

## Install

1. Put `Sentrix-0.1.3.jar` (or newer) into `plugins/`.
2. Put `sentrix-module-grim-embedded-<grimversion>.jar` into `plugins/Sentrix/modules/` (not into `plugins/`).
3. Switching from the GrimAC plugin: remove the GrimAC jar from `plugins/`. On the first start your `plugins/GrimAC/`
   folder (config, punishments, history) is copied to `plugins/Sentrix/modules/grim/grimac/`. The old folder is left
   alone.
4. Remove the old bridge jar `sentrix-module-grim-<version>.jar` from `plugins/Sentrix/modules/` if you had it. Only one
   `grim` module can be loaded; Sentrix refuses the second one with `duplicate module name 'grim'`.
5. Restart the server. Look for these lines in the log:

```
[Sentrix.grim] Copied plugins/GrimAC to plugins/Sentrix/modules/grim/grimac ...   (first start after the plugin only)
[Sentrix.grim] Embedded GrimAC 2.3.75-... is running inside Sentrix (data folder plugins/Sentrix/modules/grim/grimac, commands /grim, ...)
[Sentrix.grim] Grim flags -> suspicion score, alerts at the core threshold.
```

## Files on the server

```
plugins/Sentrix/modules/sentrix-module-grim-embedded-<grimversion>.jar
plugins/Sentrix/modules/grim/config.yml         Sentrix side: weights per check, cooldown, alert level
plugins/Sentrix/modules/grim/messages.yml       Sentrix alert texts
plugins/Sentrix/modules/grim/grimac/            Grim's own files (config.yml, messages.yml, punishments.yml,
                                                discord.yml, database, history), what plugins/GrimAC/ was
plugins/Sentrix/modules/grim/lib/grimac-<v>.jar the unpacked Grim (rewritten on update, do not edit)
plugins/Sentrix/modules/grim/bStats/config.yml  copy of plugins/bStats/config.yml (your global bStats choice applies)
```

`/grim reload` reloads Grim's files. The Sentrix settings in `grim/config.yml` are read at startup.

## Update

Download the new release, delete the old `sentrix-module-grim-embedded-*.jar` from `plugins/Sentrix/modules/`, put the
new one there and restart. Grim's files in `grim/grimac/` are kept.

## The old bridge-only jar

`sentrix-module-grim-0.1.0.jar` (MIT, release
[grim-bridge-0.1.0](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-bridge-0.1.0)) only connects an
installed GrimAC plugin to Sentrix. It still works, but the embedded jar replaces it: with the GrimAC plugin installed
the embedded jar does the same thing, without it Grim runs inside Sentrix.

## Build from source

Needs Java 21 for Gradle and Java 24 or newer for the converter (`JAVA25=/path/to/java`). The Sentrix API comes from
JitPack (`com.github.toprakeker:sentrix-api:v0.1.0`, see `gradle.properties`), GrimAC's API from `repo.grim.ac`.

```
cd grim
tools/grim-convert/convert.sh 2.3.75-f319e16        # a GrimAC version from Modrinth, or "latest", or a local jar
```

It downloads the official GrimAC release (sha512 checked), converts it (`tools/grim-convert/RULES.md`), builds
`modules/grim-embedded` with it and copies the jar to `tools/grim-convert/out/` with a `.report.txt`. It stops with
`CONVERT FAILED: [rule] ...` when a new GrimAC release changed one of the places the converter relies on.

Optional checks:
- `PAPER_DIRS=dir1:dir2` checks every Grim hook against real Paper server jars (a server folder with `libraries/` and
  `versions/`, made with `java -Dpaperclip.patchonly=true -jar paper.jar`).
- `SMOKE=1 SMOKE_TEMPLATE=<folder with paper.jar> SENTRIX_JAR=<Sentrix-0.1.3.jar>` boots a throwaway server with the
  module (`tools/grim-convert/smoke-test.sh`): no GrimAC in `/plugins`, `/grim` answers, clean stop, no ERROR line.
  `SMOKE_HOST=user@host` runs it on another machine over ssh.

Other commands: `./gradlew test` (unit tests), `./gradlew :modules:grim:build` (bridge-only jar),
`tools/grim-convert/selftest/selftest.sh` (the converter refuses simulated upstream changes),
`modules/grim-embedded/e2e/embedded-e2e.js` and `modules/grim/e2e/flag-bots.js` (mineflayer bot tests).
Converted and tested GrimAC versions: `tools/grim-convert/versions.md`.

## How it works

GrimAC's entry class `GrimACBukkitLoaderPlugin extends JavaPlugin`, and a `JavaPlugin` can only be created by Paper's
plugin loader. The converter rewrites the official release jar so that class extends `GrimHost` instead: a Bukkit
`Plugin` object named `SentrixGrim` that is never registered with Paper, so it is not in `/plugins`. Grim uses it for
its listeners, tasks, plugin channels and its PacketEvents. Only `/grim` is owned by the Sentrix plugin, because Paper
looks command owners up by name. When the module stops, the host removes everything registered for it.

The converted jar is nested in the module jar, unpacked to `lib/` and loaded by a class loader that works like a
plugin class loader: server first, then the Grim jar, then other plugins (LuckPerms, PlaceholderAPI, ViaVersion and
so on, reached through Sentrix, which soft-depends on the same plugins as GrimAC). Grim's shaded PacketEvents is
relocated, so a standalone `packetevents` plugin can stay installed (tested with 2.14.0).

## License

GPL-3.0 (`LICENSE`), because the jar contains GrimAC. `NOTICE.md` lists the GrimAC commits and every change made to
GrimAC. The Sentrix plugin stays MIT and contains no Grim code.
