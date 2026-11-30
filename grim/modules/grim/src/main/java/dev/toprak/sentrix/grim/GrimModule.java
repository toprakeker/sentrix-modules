package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.module.ModuleContext;
import dev.toprak.sentrix.api.module.SentrixModule;
import org.bukkit.plugin.Plugin;

/**
 * GrimAC bridge. Every Grim flag becomes a weighted, throttled suspicion report; when the shared score reaches the
 * core threshold, staff get an alert with Watch / Freeze / Modcheck / Invsee buttons. Without the GrimAC plugin the
 * module logs one line and does nothing.
 */
public final class GrimModule implements SentrixModule {

    private static final String GRIM_PLUGIN = "GrimAC";

    private ModuleContext ctx;
    private AutoCloseable bridge;

    @Override
    public void onLoad(ModuleContext context) {
        this.ctx = context;
    }

    @Override
    public void onEnable() {
        Plugin grimPlugin = ctx.plugin().getServer().getPluginManager().getPlugin(GRIM_PLUGIN);
        if (grimPlugin == null) {
            ctx.logger().info("GrimAC is not installed: Grim bridge stays disabled.");
            return;
        }
        BridgeSetup setup = BridgeSetup.install(ctx);
        // Attach one tick later: by then every plugin is enabled, so Grim's API is initialised whatever the load order.
        ctx.runTask(() -> attach(grimPlugin, setup));
    }

    private void attach(Plugin grimPlugin, BridgeSetup setup) {
        if (!grimPlugin.isEnabled()) {
            ctx.logger().info("GrimAC is installed but not enabled: Grim bridge stays disabled.");
            return;
        }
        try {
            GrimBridge b = new GrimBridge(ctx.plugin(), setup.sink(), setup.settings.exemptPermission(), ctx.logger());
            bridge = b;
            ctx.logger().info("Grim bridge active (GrimAC " + b.grimVersion() + "): flags -> suspicion score, alerts at the "
                    + "core threshold.");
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
                // nothing left to clean up
            }
            bridge = null;
        }
    }
}
