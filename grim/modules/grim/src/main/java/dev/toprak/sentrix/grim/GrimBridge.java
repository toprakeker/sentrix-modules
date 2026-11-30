package dev.toprak.sentrix.grim;

import ac.grim.grimac.api.AbstractCheck;
import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.GrimUser;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.plugin.GrimPlugin;
import org.bukkit.plugin.Plugin;

import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * The only class that touches Grim's API classes. It is loaded only when Grim is present, so a server without Grim
 * never sees a {@link NoClassDefFoundError} from this module. Public, with only public types in its signatures: the
 * embedded Grim module defines a second copy of this class next to the embedded Grim API (see GrimEmbeddedModule).
 */
public final class GrimBridge implements AutoCloseable {

    /** Runs after Grim's own handlers so it sees the final cancelled state. */
    private static final int PRIORITY = 1000;

    private final FlagSink sink;
    private final String exemptPermission;
    private final Logger log;
    private final GrimAbstractAPI api;
    private final GrimPlugin grim;
    private boolean warnedFailure;

    /**
     * Subscribes to Grim's flag channel.
     *
     * @param owner            the Sentrix plugin (owner of the subscription)
     * @param sink             receives the flags
     * @param exemptPermission players holding it are skipped
     * @param log              module logger
     */
    public GrimBridge(Plugin owner, FlagSink sink, String exemptPermission, Logger log) {
        this.sink = sink;
        this.exemptPermission = exemptPermission;
        this.log = log;
        this.api = GrimAPIProvider.get();
        this.grim = api.getGrimPlugin(owner);
        api.getEventBus().get(FlagEvent.class).onFlagSupplier(grim, this::onFlag, PRIORITY, true);
    }

    /** @return the Grim version string for the log */
    public String grimVersion() {
        return api.getGrimVersion();
    }

    /** Runs on Grim's netty threads; never throws into Grim. */
    private boolean onFlag(GrimUser user, AbstractCheck check, Supplier<String> verbose, boolean cancelled) {
        try {
            boolean exempt = !exemptPermission.isEmpty() && user.hasPermission(exemptPermission);
            sink.flag(user.getUniqueId(), user.getName(), check.getCheckName(), check.getViolations(),
                    verbose, cancelled, exempt);
        } catch (Throwable t) {
            if (!warnedFailure) {
                warnedFailure = true;
                log.warning("Could not process a Grim flag (further errors are not logged): " + t);
            }
        }
        return cancelled;
    }

    @Override
    public void close() {
        try {
            api.getEventBus().unregisterAllListeners(grim);
        } catch (Throwable ignored) {
            // Grim may already be shutting down
        }
    }
}
