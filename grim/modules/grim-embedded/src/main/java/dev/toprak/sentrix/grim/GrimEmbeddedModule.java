package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.module.ModuleContext;
import dev.toprak.sentrix.api.module.SentrixModule;
import dev.toprak.sentrix.grim.embedded.EmbeddedGrim;
import org.bukkit.plugin.Plugin;

import java.util.Properties;

/**
 * GrimAC inside Sentrix. The module jar carries a converted GrimAC release (see tools/grim-convert) and runs it as part
 * of Sentrix: no GrimAC entry in {@code /plugins}, {@code /grim} and the {@code grim.*} permissions work as before, and
 * every flag feeds the Sentrix suspicion score / alerts like the bridge module does.
 *
 * <p>If the real GrimAC plugin is installed, the embedded copy stays off (two Grims would check every player twice and
 * fight over the same packets) and the module only bridges to the plugin, exactly like {@code sentrix-module-grim}.</p>
 *
 * <p>Lives in the bridge's package so it can reuse the bridge classes, which this jar bundles.</p>
 */
public final class GrimEmbeddedModule implements SentrixModule {

    static final String GRIM_PLUGIN = "GrimAC";

    private ModuleContext ctx;
    private EmbeddedGrim embedded;
    private AutoCloseable bridge;

    @Override
    public void onLoad(ModuleContext context) {
        this.ctx = context;
    }

    @Override
    public void onEnable() throws Exception {
        Properties info = EmbeddedGrim.info(ctx);
        Plugin grimPlugin = ctx.plugin().getServer().getPluginManager().getPlugin(GRIM_PLUGIN);
        if (grimPlugin != null) {
            ctx.logger().info("The GrimAC plugin is installed (" + grimPlugin.getDescription().getVersion() + "): the "
                    + "embedded Grim" + (info == null ? "" : " " + info.getProperty("grim.version"))
                    + " stays off and this module only bridges GrimAC's flags into Sentrix. Remove the GrimAC jar from "
                    + "plugins/ to use the embedded copy.");
            BridgeSetup setup = BridgeSetup.install(ctx);
            ctx.runTask(() -> attachToPlugin(grimPlugin, setup));
            return;
        }
        if (info == null) {
            ctx.logger().warning("This grim module jar was built without an embedded Grim (no " + EmbeddedGrim.INFO
                    + "): nothing to run. Build it with tools/grim-convert/convert.sh, or install the GrimAC plugin.");
            return;
        }
        BridgeSetup setup = BridgeSetup.install(ctx);
        embedded = EmbeddedGrim.start(ctx, info);
        ctx.logger().info("Embedded GrimAC " + embedded.version() + " is running inside Sentrix (data folder "
                + embedded.dataFolder().getPath() + ", commands /grim, converted from "
                + info.getProperty("source.file", "?") + ").");
        // Same timing as the bridge: one tick later every plugin is enabled.
        ctx.runTask(() -> attachEmbedded(setup));
    }

    private void attachEmbedded(BridgeSetup setup) {
        if (embedded == null) {
            return;
        }
        try {
            bridge = embedded.bridge(ctx.plugin(), setup.sink(), setup.settings.exemptPermission(), ctx.logger());
            ctx.logger().info("Grim flags -> suspicion score, alerts at the core threshold.");
        } catch (Throwable t) {
            ctx.logger().warning("The embedded Grim runs, but its flags could not be bridged into Sentrix (" + t + ").");
        }
    }

    private void attachToPlugin(Plugin grimPlugin, BridgeSetup setup) {
        if (!grimPlugin.isEnabled()) {
            ctx.logger().info("GrimAC is installed but not enabled: Grim bridge stays disabled.");
            return;
        }
        try {
            GrimBridge b = new GrimBridge(ctx.plugin(), setup.sink(), setup.settings.exemptPermission(), ctx.logger());
            bridge = b;
            ctx.logger().info("Grim bridge active (GrimAC plugin " + b.grimVersion() + "): flags -> suspicion score, "
                    + "alerts at the core threshold.");
        } catch (Throwable t) {
            ctx.logger().warning("GrimAC is installed but its API could not be used (" + t + "): Grim bridge stays disabled.");
        }
    }

    @Override
    public void onDisable() {
        if (bridge != null) {
            try {
                bridge.close();
            } catch (Exception ignored) {
                // Grim may already be shutting down
            }
            bridge = null;
        }
        if (embedded != null) {
            embedded.stop();
            ctx.logger().info("Embedded GrimAC stopped.");
            embedded = null;
        }
    }
}
