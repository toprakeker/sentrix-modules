package dev.toprak.sentrix.antiesp;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Main thread: decides per player whether they are on the surface (masked) or underground (real blocks), and re-sends
 * the chunks whose masked state no longer matches, nearest first and with a per-tick limit.
 */
final class ViewerTracker implements Listener {

    /** A falling player is treated as underground this many ticks before they get there. */
    static final int FALL_LOOKAHEAD_TICKS = 8;

    private final Engine engine;
    private final Server server;
    private EntityHider entities;
    private BlockEntityRevealer blocks;
    private long tick;

    ViewerTracker(Engine engine, Server server) {
        this.engine = engine;
        this.server = server;
    }

    void wire(EntityHider entities, BlockEntityRevealer blocks) {
        this.entities = entities;
        this.blocks = blocks;
    }

    /** Starts tracking everyone already online (module enabled after players joined, or reload). */
    void trackAll() {
        for (Player p : server.getOnlinePlayers()) {
            Viewer v = engine.viewer(p.getUniqueId());
            v.bypass = p.hasPermission(engine.settings.bypassPermission());
            track(p, p.getLocation(), true);
            reconcile(v, false);
        }
    }

    /**
     * Updates one player's state from a location they are at (or about to be at).
     *
     * @param p        player
     * @param loc      the location
     * @param teleport the player jumps there (no fall prediction, urgent re-send of the chunks around them)
     */
    void track(Player p, Location loc, boolean teleport) {
        World w = loc.getWorld();
        if (w == null) {
            return;
        }
        AntiEspSettings s = engine.settings;
        Viewer v = engine.viewer(p.getUniqueId());
        UUID oldWorld = v.worldId;
        boolean oldRevealed = v.revealed;
        boolean oldDeep = v.deepWorld;
        int ocx = v.chunkX;
        int ocz = v.chunkZ;

        v.worldId = w.getUID();
        v.deepWorld = s.deepMaskIn(w.getName(), w.getEnvironment()) && s.hideBelowY() > w.getMinHeight();
        v.beWorld = s.worldAllowed(w.getName());
        v.chunkX = loc.getBlockX() >> 4;
        v.chunkZ = loc.getBlockZ() >> 4;
        v.eyeX = loc.getX();
        v.eyeY = loc.getY() + p.getEyeHeight();
        v.eyeZ = loc.getZ();

        double y = loc.getY();
        double dy = Double.isNaN(v.lastY) || teleport ? 0 : y - v.lastY;
        v.lastY = y;
        double predicted = y + Math.min(0, dy) * FALL_LOOKAHEAD_TICKS;
        if (y < s.revealBelowY() || predicted < s.revealBelowY()) {
            v.revealed = true;
            v.aboveSinceTick = -1;
        } else if (v.revealed) {
            if (y >= s.revealBelowY() + AntiEspSettings.REMASK_MARGIN) {
                if (v.aboveSinceTick < 0) {
                    v.aboveSinceTick = tick;
                }
            } else {
                v.aboveSinceTick = -1;
            }
        }
        boolean stateChanged = oldRevealed != v.revealed || !Objects.equals(oldWorld, v.worldId) || oldDeep != v.deepWorld;
        boolean movedChunk = ocx != v.chunkX || ocz != v.chunkZ;
        if (stateChanged || (movedChunk && v.revealed && s.revealRadiusChunks() > 0)) {
            reconcile(v, teleport || (v.revealed && !oldRevealed));
        }
        if (stateChanged && entities != null) {
            entities.refreshViewer(p);
        }
    }

    /**
     * Queues every chunk the client has in the wrong state, nearest first.
     *
     * @param v      viewer
     * @param urgent re-send the 3x3 chunks around the player right now, outside the per-tick limit
     */
    void reconcile(Viewer v, boolean urgent) {
        AntiEspSettings s = engine.settings;
        List<Long> wrong = new ArrayList<>();
        for (Map.Entry<Long, Boolean> e : v.sent.entrySet()) {
            long k = e.getKey();
            if (e.getValue() != v.wantsMasked(s, Viewer.keyX(k), Viewer.keyZ(k)) || v.stale.contains(k)) {
                wrong.add(k);
            }
        }
        v.queue.clear();
        if (wrong.isEmpty()) {
            return;
        }
        int cx = v.chunkX;
        int cz = v.chunkZ;
        wrong.sort(Comparator.comparingInt(k -> Math.max(Math.abs(Viewer.keyX(k) - cx), Math.abs(Viewer.keyZ(k) - cz))));
        int urgentLeft = urgent ? 9 : 0;
        for (long k : wrong) {
            if (urgentLeft > 0 && Math.max(Math.abs(Viewer.keyX(k) - cx), Math.abs(Viewer.keyZ(k) - cz)) <= 1) {
                resend(v.worldId, k);
                urgentLeft--;
            } else {
                v.queue.add(k);
            }
        }
    }

    /** Forces a re-send of every chunk a player has (mask block or limit changed on reload). */
    void resendEverything(Viewer v) {
        v.stale.addAll(v.sent.keySet());
        reconcile(v, false);
    }

    private boolean resend(UUID worldId, long key) {
        World w = worldId == null ? null : server.getWorld(worldId);
        int x = Viewer.keyX(key);
        int z = Viewer.keyZ(key);
        if (w == null || !w.isChunkLoaded(x, z)) {
            return false;
        }
        engine.resendTokens.put(new Engine.ChunkRef(worldId, key), System.currentTimeMillis() + Engine.TOKEN_MILLIS);
        long start = System.nanoTime();
        @SuppressWarnings("deprecation")
        boolean ok = w.refreshChunk(x, z);
        engine.stats.resendNanos.add(System.nanoTime() - start);
        engine.stats.resends.increment();
        return ok;
    }

    /** Called every tick. */
    void tick() {
        tick++;
        AntiEspSettings s = engine.settings;
        if (tick % 10 == 0) {
            boolean permissions = tick % 40 == 0;
            boolean all = tick % 20 == 0;
            for (Player p : server.getOnlinePlayers()) {
                Viewer v = engine.viewers.get(p.getUniqueId());
                if (v == null) {
                    continue;
                }
                boolean changed = false;
                if (permissions) {
                    boolean bypass = p.hasPermission(s.bypassPermission());
                    if (bypass != v.bypass) {
                        v.bypass = bypass;
                        changed = true;
                    }
                }
                if (v.revealed && v.aboveSinceTick >= 0 && tick - v.aboveSinceTick >= s.remaskDelayTicks()) {
                    v.revealed = false;
                    v.aboveSinceTick = -1;
                    changed = true;
                }
                if (changed) {
                    if (entities != null) {
                        entities.refreshViewer(p);
                    }
                    reconcile(v, false);
                } else if (all) {
                    reconcile(v, false);
                }
            }
        }
        if (tick % 100 == 0) {
            engine.pruneTokens();
            engine.viewers.keySet().removeIf(id -> server.getPlayer(id) == null);
        }
        drainQueues(s.resendChunksPerTick());
    }

    private void drainQueues(int budget) {
        AntiEspSettings s = engine.settings;
        List<Viewer> busy = new ArrayList<>();
        for (Viewer v : engine.viewers.values()) {
            if (!v.queue.isEmpty()) {
                busy.add(v);
            }
        }
        while (budget > 0 && !busy.isEmpty()) {
            for (Iterator<Viewer> it = busy.iterator(); it.hasNext() && budget > 0; ) {
                Viewer v = it.next();
                Iterator<Long> q = v.queue.iterator();
                if (!q.hasNext()) {
                    it.remove();
                    continue;
                }
                long k = q.next();
                q.remove();
                Boolean have = v.sent.get(k);
                boolean wrong = have != null
                        && (have != v.wantsMasked(s, Viewer.keyX(k), Viewer.keyZ(k)) || v.stale.contains(k));
                if (wrong && resend(v.worldId, k)) {
                    budget--;
                }
            }
        }
    }

    int queued() {
        int n = 0;
        for (Viewer v : engine.viewers.values()) {
            n += v.queue.size();
        }
        return n;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Viewer v = engine.viewer(p.getUniqueId());
        v.bypass = p.hasPermission(engine.settings.bypassPermission());
        v.lastY = Double.NaN;
        track(p, p.getLocation(), true);
        reconcile(v, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        engine.viewers.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        Player p = e.getPlayer();
        if (from.getY() == to.getY() && from.getBlockX() >> 4 == to.getBlockX() >> 4
                && from.getBlockZ() >> 4 == to.getBlockZ() >> 4 && from.getWorld() == to.getWorld()) {
            Viewer v = engine.viewers.get(p.getUniqueId());
            if (v != null) {
                v.eyeX = to.getX();
                v.eyeZ = to.getZ();
            }
            return;
        }
        track(p, to, false);
        int hide = engine.settings.hideBelowY();
        if (entities != null && from.getY() >= hide && to.getY() < hide) {
            entities.targetMoved(p, to);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Location to = e.getTo();
        if (to == null) {
            return;
        }
        Player p = e.getPlayer();
        track(p, to, true);
        if (entities != null && to.getY() < engine.settings.hideBelowY()) {
            entities.targetMoved(p, to);
        }
        if (blocks != null) {
            blocks.revealNear(p, to);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        track(e.getPlayer(), e.getPlayer().getLocation(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        track(e.getPlayer(), e.getRespawnLocation(), true);
    }
}
