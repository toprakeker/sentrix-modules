# Sentrix GrimAC module

Bridges [GrimAC](https://grim.ac) into Sentrix through Grim's official API (`ac.grim.grimac:GrimAPI`, repo
`https://repo.grim.ac/snapshots`, compiled against 1.6.0.13 = the API bundled in GrimAC 2.3.75; `compileOnly`, never shaded).

- Every Grim `FlagEvent` (typed event channel, priority 1000, supplier handler so verbose text is only built for reported
  flags) becomes a `suspicion.report(player, name, "grim", "<Check>: vl=<n> <verbose>", weight)`.
- Weight per check name (`suspicion.weights`, case-insensitive, `Name*` prefix wildcard, longest prefix wins), fallback
  `suspicion.default-weight`; `suspicion.ignore` and weights `<= 0` drop a check.
- Throttle: per player and check, one report per `suspicion.cooldown-seconds` (default 5). Dropped flags are counted and the
  next report says `(+N more)`, so a noisy check (for example TickTimer) cannot flood the score or the history.
- Players with `exempt-permission` (default `grim.exempt`) are ignored; flags another plugin cancelled are ignored.
- When a Grim flag pushes the shared score over the core threshold (`suspicion.threshold`), a `grim` alert is raised with
  buttons **Watch** (`/spectate <p>`, only if that command exists), **Freeze**, **Modcheck** (only if `/modcheck` exists) and
  **Invsee**. Note: the core also raises its own `suspicion` alert at the same moment; set the core option
  `suspicion.alert-on-threshold: false` if only the Grim alert is wanted.
- Optional, default off: `auto.modcheck` runs `/modcheck <player>` and `auto.decoy` runs `/decoy <player>` from the console
  when the threshold is reached (online player, command must exist, otherwise one warning).
- No GrimAC on the server: one info line (`GrimAC is not installed: Grim bridge stays disabled.`), nothing registered.
  Grim present but its API unusable: one warning, bridge stays off. The bridge attaches one tick after startup, so the plugin
  load order does not matter.

Config and messages are in `config.yml` / `messages.yml` next to this module (`plugins/Sentrix/modules/grim/`), read at startup.

## Boot test

`e2e/flag-bots.js` joins an offline mineflayer bot that reports positions far beyond walking speed, which makes Grim flag
`Simulation`, `GroundSpoof`, `TickTimer` and `Timer`. Server setup:
throwaway Paper 1.21.11, `GrimAC` jar + Sentrix core in `plugins/`, `sentrix-module-grim-<ver>.jar` in `plugins/Sentrix/modules/`,
for a short test set `suspicion.cooldown-seconds: 2` and `default-weight: 2.5` in the module config.

## Embedded alternative

`modules/grim-embedded` (GPL-3.0, see `../../README.md`) bundles these bridge classes together with a converted GrimAC release, so no
GrimAC plugin is needed. It uses the same module name (`grim`), data folder and config, so only one of the two jars
may be in `plugins/Sentrix/modules/`. `GrimBridge` and `FlagSink` are public for that module: it defines a second
`GrimBridge` inside the embedded Grim's class loader.
