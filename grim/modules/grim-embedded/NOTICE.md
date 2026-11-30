# Sentrix grim module (embedded GrimAC): license notice

This module jar (`sentrix-module-grim-embedded-<grimversion>.jar`) is licensed under the **GNU General Public License
v3.0** (full text: `LICENSE` next to this file, also inside the jar at `META-INF/sentrix-grim/LICENSE`).

It contains:

1. **GrimAC** (https://github.com/GrimAnticheat/Grim, GPL-3.0, Copyright the GrimAC contributors), the official
   Bukkit release jar named in `grim/convert.properties` (`source.file`, `source.sha256`, `grim.commit`), nested as
   `grim/grimac-payload.jar`, including the libraries GrimAC itself bundles (PacketEvents, Adventure, Cloud, fastutil,
   snakeyaml, HikariCP, ... under their own licenses, see GrimAC's repository).
   Corresponding source: https://github.com/GrimAnticheat/Grim/tree/<grim.commit> (the commit id is in
   `grim/convert.properties`).
2. **Modifications** made by `tools/grim-convert/GrimConvert.java` of the Sentrix repository (rules R1-R5 in
   `tools/grim-convert/RULES.md`): the entry class `GrimACBukkitLoaderPlugin` extends
   `dev.toprak.sentrix.grim.embedded.host.GrimHost` instead of `JavaPlugin`, and `plugin.yml` is moved to
   `META-INF/sentrix-grim/plugin.yml`. No other Grim class is changed.
3. The Sentrix module code (`dev.toprak.sentrix.grim.*`, source in `modules/grim-embedded/` and `modules/grim/` of
   the Sentrix repository). As part of this combined work it is distributed under GPL-3.0; the bridge code in
   `modules/grim/` is also available on its own under the MIT license (Sentrix core).

Sentrix core (`Sentrix-<version>.jar`) is MIT licensed and contains no GrimAC code; it loads this module like any
other module jar. Whoever distributes this module jar must also offer its corresponding source: the GrimAC source at
the commit above plus `modules/grim-embedded/`, `modules/grim/` and `tools/grim-convert/` of the Sentrix repository.

Where to get that source: the `grim/` folder of https://github.com/toprakeker/sentrix-modules (public, with a
standalone build), at the tag of the release this jar came from (`grim-<grimversion>`).
