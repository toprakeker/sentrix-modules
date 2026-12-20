# grim-convert: transformation rules

`GrimConvert.java convert` turns an official GrimAC Bukkit release jar into the payload of the Sentrix module `grim`
(embedded mode). It works on the bytecode of the release jar (Java 24+ `java.lang.classfile`, no dependencies), not on
Grim's sources, so it does not care how upstream refactors its code as long as the few hooks below still exist. Every
rule checks its precondition; when one does not hold, the run ends with `CONVERT FAILED: [<rule>] <what>` and exit
code 2, and no jar is written.

| Rule | What | Fails when |
|---|---|---|
| R1 descriptor | Read `plugin.yml` (`name`, `version`, `main`). | no `plugin.yml`, a `paper-plugin.yml` (Paper bootstrap entry), name is not `GrimAC`, entry class missing |
| R2 entry point | The `main` class must extend `org.bukkit.plugin.java.JavaPlugin`. Its superclass becomes `dev.toprak.sentrix.grim.embedded.host.GrimHost`; `super(...)`/`super.x()` calls on `JavaPlugin` in that class are retargeted to `GrimHost`. | superclass is something else, class abstract, no no-arg constructor, no `JavaPlugin` super call |
| R3 bStats | Counted, left as they are. bStats takes a `Plugin`; its opt-out is read from `<dataFolder>/../bStats/config.yml` = `plugins/Sentrix/modules/grim/bStats/`, so the module copies `plugins/bStats/config.yml` there before Grim starts. | a bStats `Metrics` constructor needs a `JavaPlugin` (the host is not one) |
| R4 JavaPlugin uses | Lists every remaining reference to `JavaPlugin` in Grim's own classes (`ac/grim/grimac/**` without `shaded/`). Only the static lookups `JavaPlugin.getProvidingPlugin/getPlugin` are allowed: they throw for classes outside a plugin class loader and Grim catches that (`BukkitResolverRegistrar.resolveClass`). Shaded libraries are listed for information. | any other use (cast, field, parameter, call) |
| R5 descriptor | `plugin.yml` moves to `META-INF/sentrix-grim/plugin.yml` (the host registers its permissions from there); `META-INF/sentrix-grim/convert.properties` records Grim version, commit, source file + sha256, entry class and rules. | - |
| R6 commands | In Grim's own classes, every `new <cloud command manager>(loader, ...)` (`*/incendo/cloud/*` or, from Grim 2.3.75-509db82 on, `*/shaded/cloud/*` constructor taking a `Plugin` first, called with `this` in the entry class or with the static loader field) gets `loader.sentrixCommandOwner()` as first argument, i.e. the Sentrix plugin. Paper resolves a command's owner by NAME in the plugin manager (`APICommandMeta#plugin`, `requireNonNull`), so a command owned by the unregistered host crashes the server at startup (`SimpleHelpMap.initializeCommands`). | a cloud manager is built with another first argument, or none is found at all |

Everything else stays byte-identical (resources, shaded libraries, every other class).

## Verify (`GrimConvert.java verify <payload> <module.jar> <paper-dir>...`)

After the module jar is built, `verify` resolves, against each Paper server's own `libraries/` + `versions/` jars:

- every member Grim uses on its loader object (owner = entry class or `GrimHost`) through
  `entry -> GrimHost -> PluginBase -> Plugin ...`: an unresolved one fails as `[verify hook <server>]`. This is the
  contract between Grim and the host: when upstream starts calling a `JavaPlugin` method the host does not offer,
  the report names it and the caller (the host already offers `getFile()`, `getClassLoader()` and the config methods
  of `JavaPlugin`, which 2.3.75 does not use);
- Grim's own references to the server API (`org.bukkit`, `io.papermc`, `com.destroystokyo`, `org.spigotmc`,
  `net.md_5`): unresolved ones are printed for information only, Grim guards version-specific calls itself.

Not a converter job: API types that changed shape since Grim's build target (`InventoryView` class -> interface in
1.21, old enums -> interfaces, renamed fields). Paper fixes those per server version while loading a plugin's classes
(`UnsafeValues#processClass`, CraftBukkit's Commodore, chosen by the plugin's `api-version`), and the module's class
loader runs the same step on every Grim class (`PaperRewriter`). Rewriting them here would tie the jar to one server
version range.

Create the `libraries/`/`versions/` folders of a server with `java -Dpaperclip.patchonly=true -jar paper.jar`.

## Adding or changing a rule

1. `java GrimConvert.java scan <grimac-bukkit.jar>` lists every `JavaPlugin` reference of a new release.
2. Change the rule in `GrimConvert.java` (keep the precondition check and the report line), or add the missing method
   to `GrimHost` when `verify` names one.
3. Run `convert.sh` with `SMOKE=1` for the new release and at least one older one (see `../../README.md`).
4. Raise `CONVERTER_VERSION` in `GrimConvert.java` when the output of an existing version changes.
