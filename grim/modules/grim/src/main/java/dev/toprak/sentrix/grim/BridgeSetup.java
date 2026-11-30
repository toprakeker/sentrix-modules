package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.module.ModuleContext;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;

/**
 * The Sentrix side of the Grim bridge, shared by the bridge-only module and the embedded Grim module: settings, the
 * flag processor (weights, throttle), the threshold listener with the staff alert, and the prune task. Grim itself is
 * attached separately through {@link GrimBridge}.
 */
final class BridgeSetup {

    final GrimSettings settings;
    final FlagProcessor processor;

    private BridgeSetup(GrimSettings settings, FlagProcessor processor) {
        this.settings = settings;
        this.processor = processor;
    }

    /**
     * Reads the module config and registers the listener and the prune task through the module context.
     *
     * @param ctx module context
     * @return the setup
     */
    static BridgeSetup install(ModuleContext ctx) {
        GrimSettings settings = GrimSettings.parse(ctx.config(), line -> ctx.logger().warning(line));
        FlagProcessor processor = new FlagProcessor(settings, System::currentTimeMillis,
                ctx.sentrix().suspicion()::report);
        GrimAlertFactory factory = new GrimAlertFactory(
                (key, ph) -> PlainTextComponentSerializer.plainText().serialize(ctx.messages().render(key, ph)),
                label -> Bukkit.getCommandMap().getCommand(label) != null);
        ctx.registerListener(new ThresholdListener(settings, processor, factory, ctx.sentrix().alerts(),
                label -> Bukkit.getCommandMap().getCommand(label) != null,
                id -> Bukkit.getPlayer(id) != null,
                command -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command),
                ctx.logger()));
        ctx.runTaskTimer(processor::prune, 20L * 60 * 5, 20L * 60 * 5);
        return new BridgeSetup(settings, processor);
    }

    /** @return the processor as a public sink for {@link GrimBridge} */
    FlagSink sink() {
        return (id, name, check, violation, verbose, cancelled, exempt) ->
                processor.process(id, name, check, violation, verbose, cancelled, exempt);
    }
}
