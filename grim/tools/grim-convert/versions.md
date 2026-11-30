# Converted GrimAC releases

Converter version 1 (rules R1-R6), Sentrix 0.1.2 (2.3.75-e457d55 and 2.3.75-f319e16 converted, verified and boot-tested
again with Sentrix 0.1.3 and 0.1.4 on 2026-11-30; module version `<sentrix>+grimac-<grim>`), target Paper 1.21.11 (build 132), Java 21, tested 2026-11-30 on a
Paper 1.21.11 test server. "verify" = `GrimConvert verify` against the 1.21.11 server jars; "boot" = `smoke-test.sh`
(`/plugins` without GrimAC, `/grim version` + `/grim help`, Sentrix bridge attached, clean stop, no ERROR line);
"bots" = `modules/grim-embedded/e2e/embedded-e2e.js`.

| GrimAC (Modrinth) | convert | verify | boot | bots | Notes |
|---|---|---|---|---|---|
| 2.3.75-f319e16 (newest, 2026-11-25) | OK | OK | PASS | - | `convert.sh latest` |
| 2.3.75-e457d55 | OK | OK | PASS | PASS 10/10 embedded, 10/10 with the GrimAC plugin (bridge mode) | with LuckPerms 5.5.71 + packetevents 2.14.0 plugin; data migrated from `plugins/GrimAC` |
| 2.3.74 | OK | OK | PASS | - | |
| 2.3.73-302bed1 | OK | FAIL `[verify bridge]` | Grim runs, bridge off | - | Grim API too old for the bridge (no typed `EventBus.get` / `FlagEvent.Channel.onFlagSupplier`, GrimAPI < 1.6). Grim itself boots and `/grim` works. |
| 2.3.72-7c5aae9 | OK | FAIL `[verify bridge]` | Grim errors | - | its PacketEvents does not support 1.21.11 (max 1.21.8); the original GrimAC 2.3.72 plugin logs the same errors on this server |
| 2.3.71, 2.3.70 | FAIL R4 + R6 | - | - | - | older architecture (`GrimAC extends JavaPlugin`, `GrimAPI.getPlugin()` returns a `JavaPlugin` used everywhere); refused with the full list of uses |

Converter self-test (`selftest/selftest.sh`, simulated upstream changes on the 2.3.75 jar): entry class no longer a
`JavaPlugin` -> R2, a `JavaPlugin` cast -> R4, command manager built without the loader -> R6, a new `JavaPlugin`
method used on the loader -> `[verify hook]`: 5/5 refused as expected. The Fabric jar is refused by R1.
