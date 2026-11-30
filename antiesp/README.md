# Anti-ESP module

`sentrix-module-antiesp-<version>.jar` makes every player get only what they could see from where they really are, so
freecam, ESP and x-ray mods find nothing useful underground or behind walls.

## Requirements

- **Sentrix 0.1.4 or newer.** Sentrix 0.1.4 loads after PacketEvents and passes `/sentrix antiesp ...` to the module.
- The **packetevents** plugin, 2.14.0 or newer, installed as its own plugin in `plugins/` (a copy built into another
  plugin does not count). Get it from [Modrinth](https://modrinth.com/plugin/packetevents) or
  [GitHub](https://github.com/retrooper/packetevents). Without it the module logs
  `PacketEvents is not installed: anti-ESP stays off` and does nothing else.
- Paper 1.20.1 or newer. The full bot test passed on Paper 1.20.1, 1.21.11 and 26.1.2; Paper 26.3 was only started
  with it (the module starts and `status` works).

## Install

1. Install PacketEvents and Sentrix 0.1.4+ into `plugins/`.
2. Put `sentrix-module-antiesp-<version>.jar` into `plugins/Sentrix/modules/` (not into `plugins/`).
3. Restart. The log shows `[Sentrix.antiesp] Anti-ESP active (PacketEvents 2.14.0): ...`.

Settings: `plugins/Sentrix/modules/antiesp/config.yml` (every key has a comment), texts in `messages.yml` there.
`/sentrix antiesp reload` applies changes without a restart.

## What it hides

1. **The deep layer.** Players on the surface get every block below `deep-mask.hide-below-y` (default Y 0) as
   `mask-block` (default deepslate): caves, ores, bases, water, chest contents and sign text down there are never
   sent to them. When a player's feet go below `reveal-below-y` (default Y 20) the real blocks within
   `reveal-radius-chunks` (default 8) are sent. A teleport counts at once, and a falling player gets the real blocks
   before landing. After coming back up, the layer is masked again after `remask-delay-seconds` (default 3).
2. **Players and mobs down there.** Entities below the limit are not sent to players who have the layer masked, and
   come back in full as soon as that player may see them. Hidden players stay in the tab list
   (`entities.keep-in-tab-list`).
3. **Containers out of sight** (`block-entities`). Chests, trapped chests, barrels, shulker boxes, spawners and ender
   chests farther than `reveal-distance` (default 10 blocks) are sent as the block around them until the player is
   close or can see them (only full solid blocks block the view; glass, leaves and slabs do not).

Staff with `sentrix.antiesp.bypass` (default: ops) see everything. Only the overworld is masked by default
(`enabled-environments`); worlds in `disabled-worlds` are left alone.

## Commands and permissions

`/antiesp ...` and `/sentrix antiesp ...` are the same command.

| Command | Permission | |
|---|---|---|
| `/sentrix antiesp status [player]` | `sentrix.antiesp.admin` | worlds, players on the surface and underground, chunks masked and re-sent, hidden entities and containers, cost |
| `/sentrix antiesp reload` | `sentrix.antiesp.admin` | re-read config.yml; chunks are sent again if the mask changed |

| Permission | Default | |
|---|---|---|
| `sentrix.antiesp.admin` | op | the command |
| `sentrix.antiesp.bypass` | op | see everything (name set by `bypass-permission`) |

## Cost

Measured on a Paper 1.21.11 test server with 5 bots that all jump between the surface and a cave every 6 to 8 seconds
(the worst case) and 20 chests around them: the module's own work on the main thread was 0.58 ms per tick on average.
Server tick time went from 4.4-4.8 ms to 5.2-7.0 ms, most of it the server sending the cave mobs when the bots arrive.
The container sight checks have a time budget (`block-entities.max-ms-per-tick`, default 1.0 ms); turn
`block-entities` off on servers with very many containers if tick time is tight.

## Works with

- **Paper anti-xray** (`engine-mode: 2`): tested together. Keep it on: this module does not hide anything above the
  limit.
- **GrimAC**: a real 1.21.11 client fell through the reveal level 10 times and teleported into the masked layer: 0 Grim
  alerts, with and without anti-ESP.

## Limits

- Players between the limit and the surface see everything above the limit (that is Paper anti-xray's job).
- Biomes below the limit are sent as they are.
- An underground player with freecam sees the real blocks within `reveal-radius-chunks`.
- A container that comes into view can appear a moment later (usually under 0.2 s).

## Build from source

Java 21. The Sentrix API comes from JitPack (`com.github.toprakeker:sentrix-api:v0.1.0`), PacketEvents from
`repo.codemc.io` (compile only, never bundled).

```
cd antiesp
./gradlew test build      # build/libs/sentrix-module-antiesp-<version>.jar
```

The jar is reproducible: building a release tag gives the same sha256 as the jar on that release.

## License

MIT, see [LICENSE](LICENSE). PacketEvents is not included in the jar.
