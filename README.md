# Sentrix Official Modules

Optional modules for [Sentrix](https://github.com/toprakeker/sentrix-api), the staff toolkit for Paper servers.

A module is a jar that adds a feature to Sentrix. It is not a Paper plugin: it goes into `plugins/Sentrix/modules/`,
Sentrix loads it at startup, and it uses Sentrix's alerts, cases and suspicion score. Sentrix runs fine without any
module; install only the ones you want.

## Install

1. Install Sentrix: `Sentrix-<version>.jar` into `plugins/` (from [Modrinth](https://modrinth.com/plugin/sentrix) or
   the Sentrix release page).
2. Download a module jar from [Releases](https://github.com/toprakeker/sentrix-modules/releases) and put it into
   `plugins/Sentrix/modules/` (not into `plugins/`).
3. Restart the server. `/sentrix modules` lists the loaded modules. Module settings are in
   `plugins/Sentrix/modules/<module>/`.

Modules are only loaded at startup, so adding, removing or updating one always needs a restart.

## Modules

| Module | What it does | License | Needs | Download |
|---|---|---|---|---|
| [Grim](grim/) (`grim`, embedded GrimAC) | GrimAC runs inside Sentrix, no separate plugin. Grim flags count toward the Sentrix suspicion score and staff alerts. `/grim` and the `grim.*` permissions work as with the plugin. | GPL-3.0 | Sentrix 0.1.3+, Java 21 | [grim-2.3.75-f319e16](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-2.3.75-f319e16) (newest GrimAC), [grim-2.3.75-e457d55](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-2.3.75-e457d55) |
| Grim bridge (`grim`, old) | Only connects an installed GrimAC plugin to Sentrix. Replaced by the Grim module above, which does the same when the GrimAC plugin is installed. | MIT | Sentrix 0.1.0+, GrimAC plugin | [grim-bridge-0.1.0](https://github.com/toprakeker/sentrix-modules/releases/tag/grim-bridge-0.1.0) |

Both Grim jars use the module name `grim`: keep only one of them in `plugins/Sentrix/modules/`.

## Update a module

1. Download the new release.
2. Delete the old jar of that module from `plugins/Sentrix/modules/` (two jars with the same module name are refused).
3. Put the new jar there and restart. The module's settings folder is kept.

Each release lists the sha256 of its jar(s) so you can check the download.

## Layout of this repository

- One folder per module (`grim/`, ...) with its README, LICENSE and full source.
- One GitHub release per module version, tagged `<module>-<version>` (for example `grim-2.3.75-f319e16`), with the
  jar(s) attached.

## Licenses

Every module folder has its own license file. The Grim module is GPL-3.0 because it contains GrimAC
(see [grim/NOTICE.md](grim/NOTICE.md)); its complete source, including the converter that builds it from the official
GrimAC release, is in [grim/](grim/). The Sentrix plugin itself is MIT and contains no module code.
