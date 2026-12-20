# Converted GrimAC releases

## Converter version 2 + module class loader fix (2026-12-20)

Module builds before this date have a loader bug on Paper 1.21+: the embedded Grim's classes skipped Paper's plugin
bytecode rewriting, so `BukkitPlatformInventory` threw `IncompatibleClassChangeError: Found interface
org.bukkit.inventory.InventoryView, but class was expected` many times a second while players played (Snowy SMP,
2026-12-13). The module now runs `UnsafeValues#processClass` (Commodore) on every Grim class with Grim's own
`api-version` (`PaperRewriter`), exactly like Paper does for the GrimAC plugin. Converter version 2 also finds the
cloud command manager after Grim moved it to `shaded/cloud/` (2.3.75-509db82).

| GrimAC (Modrinth) | convert | verify | boot matrix (Sentrix 0.1.4) | Snowy-like soak | Notes |
|---|---|---|---|---|---|
| 2.3.75-509db82 (newest, 2026-12-20) | OK (R6 with `shaded/cloud`) | OK 1.20.6/1.21.11/26.3 | PASS 10/10: 1.20.1, 1.20.4, 1.20.6, 1.21.1, 1.21.4, 1.21.8, 1.21.11, 26.1.2, 26.2, 26.3 | - | |
| 2.3.75-62963a7 (Snowy SMP's GrimAC plugin since 2026-12-13) | OK | OK 1.20.6/1.21.11/26.3 | PASS 10/10 (same versions) | PASS: 0 linkage errors in 11 min of bot play (old jar: 4632 in 150 s); cheat bot flagged like the GrimAC plugin | |
| 2.3.75-e457d55 (old build, Snowy until 2026-12-13) | - | - | - | old jar: 4632 ICCE in 150 s | reproduction of the bug |

## Converter version 1 (2026-11-30)

Converter version 1 (rules R1-R6), Sentrix 0.1.2 (2.3.75-e457d55 and 2.3.75-f319e16 converted, verified and boot-tested
again with Sentrix 0.1.3 and 0.1.4 on 2026-11-30; module version `<sentrix>+grimac-<grim>`), target Paper 1.21.11 (build 132), Java 21, tested 2026-11-30 on
Çağatay PC. "verify" = `GrimConvert verify` against the 1.21.11 server jars; "boot" = `smoke-test.sh`
(`/plugins` without GrimAC, `/grim version` + `/grim help`, Sentrix bridge attached, clean stop, no ERROR line);
"bots" = `modules/grim-embedded/e2e/embedded-e2e.js`.

| GrimAC (Modrinth) | convert | verify | boot | bots | Notes |
|---|---|---|---|---|---|
| 2.3.75-f319e16 (newest, 2026-11-25) | OK | OK | PASS | - | `convert.sh latest` |
| 2.3.75-e457d55 (Snowy SMP) | OK | OK | PASS | PASS 10/10 embedded, 10/10 with the GrimAC plugin (bridge mode) | with LuckPerms 5.5.71 + packetevents 2.14.0 plugin; data migrated from `plugins/GrimAC` |
| 2.3.74 | OK | OK | PASS | - | |
| 2.3.73-302bed1 | OK | FAIL `[verify bridge]` | Grim runs, bridge off | - | Grim API too old for the bridge (no typed `EventBus.get` / `FlagEvent.Channel.onFlagSupplier`, GrimAPI < 1.6). Grim itself boots and `/grim` works. |
| 2.3.72-7c5aae9 | OK | FAIL `[verify bridge]` | Grim errors | - | its PacketEvents does not support 1.21.11 (max 1.21.8); the original GrimAC 2.3.72 plugin logs the same errors on this server |
| 2.3.71, 2.3.70 | FAIL R4 + R6 | - | - | - | older architecture (`GrimAC extends JavaPlugin`, `GrimAPI.getPlugin()` returns a `JavaPlugin` used everywhere); refused with the full list of uses |

Converter self-test (`selftest/selftest.sh`, simulated upstream changes on the 2.3.75 jar): entry class no longer a
`JavaPlugin` -> R2, a `JavaPlugin` cast -> R4, command manager built without the loader -> R6, a new `JavaPlugin`
method used on the loader -> `[verify hook]`: 5/5 refused as expected. The Fabric jar is refused by R1.
