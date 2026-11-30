package dev.toprak.sentrix.antiesp;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import dev.toprak.sentrix.api.module.ModuleContext;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Everything that needs PacketEvents. Only created when the packetevents plugin is enabled, so the module class itself
 * loads fine on servers without it.
 */
final class AntiEspRuntime {

    private final ModuleContext ctx;
    private final Server server;
    private final Engine engine;
    private final BlockEntityMasker blockEntities = new BlockEntityMasker();
    private final ViewerTracker tracker;
    private final EntityHider entities;
    private final BlockEntityRevealer revealer;
    private PacketListenerCommon listener;

    AntiEspRuntime(ModuleContext ctx, AntiEspSettings settings) {
        this.ctx = ctx;
        this.server = ctx.plugin().getServer();
        this.engine = new Engine(settings, resolveMask(settings.maskBlock(), line -> ctx.logger().warning(line)));
        this.tracker = new ViewerTracker(engine, server);
        this.entities = new EntityHider(engine, server, ctx.plugin(), line -> ctx.logger().warning(line));
        this.revealer = new BlockEntityRevealer(engine, server);
        tracker.wire(entities, revealer);
    }

    static Engine.MaskBlock resolveMask(String name, Consumer<String> warn) {
        ClientVersion version = PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();
        StateType type = StateTypes.getByName(name.replace("minecraft:", ""));
        if (type == null || type.isAir()) {
            warn.accept("deep-mask.mask-block '" + name + "' is not a solid block on this server, using minecraft:deepslate");
            type = StateTypes.DEEPSLATE;
        }
        WrappedBlockState state = WrappedBlockState.getDefaultState(version, type);
        int air = WrappedBlockState.getDefaultState(version, StateTypes.AIR).getGlobalId();
        return new Engine.MaskBlock(state.getGlobalId(), state, air);
    }

    void start() {
        listener = PacketEvents.getAPI().getEventManager()
                .registerListener(new PacketFilter(engine, blockEntities, ctx.logger()), PacketListenerPriority.LOWEST);
        ctx.registerListener(tracker);
        ctx.registerListener(entities);
        ctx.runTaskTimer(this::tick, 1L, 1L);
        tracker.trackAll();
        ctx.logger().info(summary());
    }

    private long ticks;

    private void tick() {
        long start = System.nanoTime();
        try {
            AntiEspSettings s = engine.settings;
            tracker.tick();
            if (s.entitiesEnabled() && ++ticks % s.entityIntervalTicks() == 0) {
                entities.cycle();
            }
            if (s.blockEntitiesEnabled()) {
                revealer.tick();
            }
        } catch (RuntimeException e) {
            engine.stats.errors.increment();
            ctx.logger().log(java.util.logging.Level.WARNING, "anti-ESP tick failed", e);
        } finally {
            engine.stats.tickTook(System.nanoTime() - start);
        }
    }

    String summary() {
        AntiEspSettings s = engine.settings;
        List<String> parts = new ArrayList<>();
        if (s.deepEnabled()) {
            parts.add("blocks below Y " + s.hideBelowY() + " shown as " + s.maskBlock().replace("minecraft:", "")
                    + " until a player is below Y " + s.revealBelowY());
        }
        if (s.entitiesEnabled()) {
            parts.add("entities down there hidden");
        }
        if (s.blockEntitiesEnabled()) {
            parts.add("containers out of sight hidden beyond " + s.blockEntityRevealDistance() + " blocks");
        }
        String what = parts.isEmpty() ? "everything turned off in config.yml" : String.join(", ", parts);
        return "Anti-ESP active (PacketEvents " + PacketEvents.getAPI().getVersion() + "): " + what + ".";
    }

    /**
     * Applies new settings without a restart.
     *
     * @param next the new settings
     */
    void apply(AntiEspSettings next) {
        AntiEspSettings old = engine.settings;
        Engine.MaskBlock mask = resolveMask(next.maskBlock(), line -> ctx.logger().warning(line));
        boolean chunksChanged = old.hideBelowY() != next.hideBelowY() || mask.id() != engine.mask.id()
                || old.deepEnabled() != next.deepEnabled() || old.blockEntitiesEnabled() != next.blockEntitiesEnabled()
                || !old.blockEntityTypes().equals(next.blockEntityTypes())
                || old.blockEntityRevealDistance() != next.blockEntityRevealDistance();
        engine.mask = mask;
        engine.settings = next;
        blockEntities.clearCache();
        if (!next.entitiesEnabled()) {
            entities.showAll();
        }
        tracker.trackAll();
        if (chunksChanged) {
            for (Viewer v : engine.viewers.values()) {
                tracker.resendEverything(v);
            }
        }
        for (Player p : server.getOnlinePlayers()) {
            entities.refreshViewer(p);
        }
    }

    void stop() {
        if (listener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(listener);
            listener = null;
        }
        entities.showAll();
    }

    /** @return status lines as placeholder maps for the messages file */
    Status status() {
        AntiEspSettings s = engine.settings;
        int surface = 0;
        int under = 0;
        int bypass = 0;
        int hiddenBlocks = 0;
        for (Player p : server.getOnlinePlayers()) {
            Viewer v = engine.viewers.get(p.getUniqueId());
            if (v == null) {
                continue;
            }
            if (v.bypass) {
                bypass++;
            } else if (v.revealed) {
                under++;
            } else {
                surface++;
            }
            hiddenBlocks += v.hiddenBlockCount();
        }
        List<String> worlds = new ArrayList<>();
        for (World w : server.getWorlds()) {
            if (s.deepMaskIn(w.getName(), w.getEnvironment()) && s.hideBelowY() > w.getMinHeight()) {
                worlds.add(w.getName());
            }
        }
        Stats st = engine.stats;
        return new Status(s, String.join(", ", worlds), surface, under, bypass, st.chunksMasked.sum(), st.chunksReal.sum(),
                st.resends.sum(), st.resendsSkipped.sum(), tracker.queued(), st.packetsDropped.sum(),
                entities.hiddenCount(), hiddenBlocks, st.blockEntitiesRevealed.sum(), st.raycasts.sum(),
                st.maskMicros(), st.mainMillisPerTick(), st.peakMillis(), st.resendMicros(), st.errors.sum());
    }

    /**
     * @param p player
     * @return one player's state, or null if not tracked
     */
    PlayerStatus status(Player p) {
        Viewer v = engine.viewers.get(p.getUniqueId());
        if (v == null) {
            return null;
        }
        int masked = 0;
        for (Boolean b : v.sent.values()) {
            if (b) {
                masked++;
            }
        }
        String state = v.bypass ? "bypass" : !v.deepWorld ? "no-mask-world" : v.revealed ? "underground" : "surface";
        return new PlayerStatus(state, p.getLocation().getBlockY(), masked, v.sent.size(),
                entities.hiddenCount(p.getUniqueId()), v.hiddenBlockCount());
    }

    record Status(AntiEspSettings settings, String worlds, int surface, int underground, int bypass, long chunksMasked,
                  long chunksReal, long resends, long resendsSkipped, int queued, long dropped, int entitiesHidden,
                  int blocksHidden, long blocksRevealed, long raycasts, double maskMicros, double mainMs, double peakMs,
                  double resendMicros, long errors) {
    }

    record PlayerStatus(String state, int y, int maskedChunks, int chunks, int entitiesHidden, int blocksHidden) {
        String stateKey() {
            return state.toLowerCase(Locale.ROOT);
        }
    }
}
