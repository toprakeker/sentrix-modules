package dev.toprak.sentrix.grim.embedded;

import org.bukkit.Bukkit;
import org.bukkit.UnsafeValues;
import org.bukkit.plugin.PluginDescriptionFile;

import java.io.StringReader;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs Paper's plugin bytecode rewriting on the classes of the embedded Grim.
 *
 * <p>Paper's plugin class loader passes every class of a {@code plugin.yml} plugin through
 * {@link UnsafeValues#processClass(PluginDescriptionFile, String, byte[])} before defining it. That is where
 * CraftBukkit's {@code Commodore} adapts code compiled against an older Bukkit API to the running server: calls on
 * types that turned from a class into an interface ({@code InventoryView} since 1.21, the old enums {@code Sound},
 * {@code Attribute}, {@code Biome}, {@code Villager.Type} ...), renamed fields and rerouted methods, chosen by the
 * plugin's {@code api-version}. Grim is built that way (its {@code BukkitPlatformInventory} does
 * {@code invokevirtual InventoryView.getType()}), so without this step a 1.21+ server throws
 * {@code IncompatibleClassChangeError: Found interface org.bukkit.inventory.InventoryView, but class was expected}.</p>
 *
 * <p>The hook gets Grim's own descriptor ({@code plugin.yml} of the release, {@code api-version: "1.13"}), so every
 * class ends up exactly as in the GrimAC plugin on the same server version. If the server has no such hook (a future
 * Paper) or it fails, the class is defined unchanged and one warning is logged.</p>
 */
final class PaperRewriter implements ClassRewriter {

    /** The server side of the hook, {@code UnsafeValues#processClass} on a real server. */
    @FunctionalInterface
    interface Hook {
        byte[] process(PluginDescriptionFile description, String path, byte[] bytes) throws Exception;
    }

    private final PluginDescriptionFile description;
    private final Hook hook;
    private final Logger log;
    private final AtomicBoolean warned = new AtomicBoolean();

    PaperRewriter(PluginDescriptionFile description, Hook hook, Logger log) {
        this.description = description;
        this.hook = hook;
        this.log = log;
    }

    /**
     * @param pluginYml Grim's original {@code plugin.yml}
     * @param log       module logger
     * @return a rewriter using the running server's {@code UnsafeValues}
     * @throws Exception if the descriptor cannot be parsed
     */
    @SuppressWarnings("deprecation") // UnsafeValues is what Paper's own plugin class loader calls
    static PaperRewriter forServer(String pluginYml, Logger log) throws Exception {
        UnsafeValues unsafe = Bukkit.getUnsafe();
        return new PaperRewriter(new PluginDescriptionFile(new StringReader(pluginYml)), unsafe::processClass, log);
    }

    /** @return the {@code api-version} the classes are rewritten for */
    String apiVersion() {
        return description.getAPIVersion();
    }

    @Override
    public byte[] rewrite(String path, byte[] bytes) {
        try {
            byte[] out = hook.process(description, path, bytes);
            return out != null ? out : bytes;
        } catch (Throwable t) {
            if (warned.compareAndSet(false, true)) {
                log.log(Level.WARNING, "Paper's plugin bytecode rewriting failed for " + path + " (" + t
                        + "); this and later failing classes are loaded unchanged.", t);
            }
            return bytes;
        }
    }
}
