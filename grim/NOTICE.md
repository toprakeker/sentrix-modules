# Notice: Sentrix grim module with GrimAC embedded

The jars `sentrix-module-grim-embedded-<grimversion>.jar` released from this folder are licensed under the
**GNU General Public License v3.0** (`LICENSE` in this folder; a copy is also inside every jar at
`META-INF/sentrix-grim/LICENSE`).

## What is inside a jar

1. **GrimAC**, the anticheat by the GrimAC contributors: https://github.com/GrimAnticheat/Grim (GPL-3.0).
   Each jar contains one official GrimAC Bukkit release jar from Modrinth (https://modrinth.com/plugin/grimac),
   changed only as listed in point 2, nested as `grim/grimac-payload.jar`, including the libraries GrimAC itself
   bundles (PacketEvents, Adventure, Cloud, fastutil, snakeyaml, HikariCP and others, under their own licenses, see
   GrimAC's repository). The exact release, its sha256 and the commit are recorded inside the jar in
   `grim/convert.properties`.

   | Module release (tag) | GrimAC release | GrimAC commit (corresponding source) | sha256 of the original GrimAC jar |
   |---|---|---|---|
   | `grim-0.1.4-grimac-2.3.75-509db82` | 2.3.75-509db82 (`grimac-bukkit-2.3.75-509db82.jar`) | [509db8228f475b185881a7978fe093df2f1d7d9d](https://github.com/GrimAnticheat/Grim/tree/509db8228f475b185881a7978fe093df2f1d7d9d) | `142d215206d246be4fabbe2b95ab37d388ff24baf9293dd01c01e841f35fc5a2` |
   | `grim-0.1.4-grimac-2.3.75-62963a7` | 2.3.75-62963a7 (`grimac-bukkit-2.3.75-62963a7.jar`) | [62963a79a02c3a355edcff2a72d58c5afaff216c](https://github.com/GrimAnticheat/Grim/tree/62963a79a02c3a355edcff2a72d58c5afaff216c) | `6ceb9745aa74bdbe687fc86798aecf436c565d0aacd830fcdd926cf6a35495cc` |
   | `grim-2.3.75-f319e16` | 2.3.75-f319e16 (`grimac-bukkit-2.3.75-f319e16.jar`) | [f319e165e100205989a442ad7c9f9fa10a504cb0](https://github.com/GrimAnticheat/Grim/tree/f319e165e100205989a442ad7c9f9fa10a504cb0) | `9d1f5b33ea0803793b3f75382c30dc6461fc12be29c97fa0a85c7bf9fb59c6a1` |
   | `grim-2.3.75-e457d55` | 2.3.75-e457d55 (`grimac-bukkit-2.3.75-e457d55.jar`) | [e457d556692333748f9d85a095b268287d81e244](https://github.com/GrimAnticheat/Grim/tree/e457d556692333748f9d85a095b268287d81e244) | `e148e9ebe72d200880e973e31129f82f84460634a1f03f79aea98d2af03149eb` |

2. **What was changed in GrimAC.** `tools/grim-convert/GrimConvert.java` (this folder) rewrites the release jar's
   bytecode with the rules in `tools/grim-convert/RULES.md`:
   - the entry class `ac.grim.grimac.platform.bukkit.GrimACBukkitLoaderPlugin` extends
     `dev.toprak.sentrix.grim.embedded.host.GrimHost` instead of `org.bukkit.plugin.java.JavaPlugin` (its `super`
     calls are pointed at `GrimHost`);
   - the `/grim` command manager is created with the Sentrix plugin as command owner (`sentrixCommandOwner()`),
     because Paper looks command owners up by name;
   - `plugin.yml` is moved to `META-INF/sentrix-grim/plugin.yml` (so Paper never loads the jar as a plugin) and
     `META-INF/sentrix-grim/convert.properties` is added.
   No other GrimAC class or resource is changed.

3. **The Sentrix module code** (`dev.toprak.sentrix.grim.*`): `modules/grim-embedded/` (host, class loader, start and
   stop of the embedded Grim) and `modules/grim/` (the bridge from Grim flags to the Sentrix suspicion score). As part
   of this combined work it is distributed under GPL-3.0. The bridge code in `modules/grim/` is also available on its own
   under the MIT license (that is the old bridge-only jar `sentrix-module-grim-0.1.0.jar`, source also in
   https://github.com/toprakeker/sentrix-api/tree/main/examples/grim-module).

The Sentrix plugin itself (`Sentrix-<version>.jar`) contains no GrimAC code; it loads this module from
`plugins/Sentrix/modules/` like any other module jar.

## Corresponding source

Everything needed to rebuild a released jar: the GrimAC commit listed above (or simply the official release jar, which
`tools/grim-convert/convert.sh` downloads from Modrinth and checks by sha512) plus this `grim/` folder at the release
tag. See "Build from source" in `README.md`.
