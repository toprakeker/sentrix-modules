package dev.toprak.sentrix.antiesp;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Main thread side of block entity hiding: sends a hidden chest/barrel/... back to a player as soon as they are within
 * the reveal distance or have a clear line of sight to it from their eyes. Line of sight is a voxel walk through the
 * server's blocks (only opaque, full blocks block it), limited by a time budget per tick.
 */
final class BlockEntityRevealer {

    private record Task(UUID player, long pos) {
    }

    private final Engine engine;
    private final Server server;
    private final boolean[] occluding = new boolean[Material.values().length];
    private final ArrayDeque<Task> work = new ArrayDeque<>();
    private long tick;

    BlockEntityRevealer(Engine engine, Server server) {
        this.engine = engine;
        this.server = server;
        for (Material m : Material.values()) {
            try {
                occluding[m.ordinal()] = !m.isLegacy() && m.isBlock() && m.isOccluding();
            } catch (RuntimeException e) {
                occluding[m.ordinal()] = false;
            }
        }
    }

    /** Called every tick. */
    void tick() {
        AntiEspSettings s = engine.settings;
        tick++;
        if (tick % 2 == 0) {
            for (Player p : server.getOnlinePlayers()) {
                Viewer v = engine.viewers.get(p.getUniqueId());
                if (v != null && !v.hiddenBlocks.isEmpty()) {
                    revealNear(p, v, p.getEyeLocation(), s.blockEntityRevealDistance());
                }
            }
        }
        long deadline = System.nanoTime() + (long) (s.blockEntityBudgetMs() * 1_000_000);
        if (work.isEmpty()) {
            refill();
        }
        double check2 = (double) s.blockEntityCheckDistance() * s.blockEntityCheckDistance();
        Player cachedPlayer = null;
        Viewer cachedViewer = null;
        Location eye = null;
        while (!work.isEmpty() && System.nanoTime() < deadline) {
            Task t = work.poll();
            if (cachedPlayer == null || !cachedPlayer.getUniqueId().equals(t.player())) {
                cachedPlayer = server.getPlayer(t.player());
                cachedViewer = engine.viewers.get(t.player());
                eye = cachedPlayer == null ? null : cachedPlayer.getEyeLocation();
            }
            if (cachedPlayer == null || cachedViewer == null || !isHidden(cachedViewer, t.pos())) {
                continue;
            }
            int x = Viewer.blockX(t.pos());
            int y = Viewer.blockY(t.pos());
            int z = Viewer.blockZ(t.pos());
            double dx = x + 0.5 - eye.getX();
            double dy = y + 0.5 - eye.getY();
            double dz = z + 0.5 - eye.getZ();
            if (dx * dx + dy * dy + dz * dz > check2) {
                continue;
            }
            if (visible(eye.getWorld(), eye.getX(), eye.getY(), eye.getZ(), x, y, z)) {
                reveal(cachedPlayer, cachedViewer, t.pos());
            }
        }
    }

    private void refill() {
        for (Viewer v : engine.viewers.values()) {
            for (Set<Long> set : v.hiddenBlocks.values()) {
                for (long pos : set) {
                    work.add(new Task(v.id, pos));
                }
            }
        }
    }

    int pending() {
        return work.size();
    }

    private static boolean isHidden(Viewer v, long pos) {
        Set<Long> set = v.hiddenBlocks.get(Viewer.chunkKey(Viewer.blockX(pos) >> 4, Viewer.blockZ(pos) >> 4));
        return set != null && set.contains(pos);
    }

    /**
     * Reveals hidden blocks close to a location right away (teleports).
     *
     * @param p  player
     * @param to where the player is going
     */
    void revealNear(Player p, Location to) {
        Viewer v = engine.viewers.get(p.getUniqueId());
        if (v != null && !v.hiddenBlocks.isEmpty() && to.getWorld() == p.getWorld()) {
            revealNear(p, v, to.clone().add(0, p.getEyeHeight(), 0), engine.settings.blockEntityRevealDistance());
        }
    }

    private void revealNear(Player p, Viewer v, Location eye, int distance) {
        double d2 = (double) distance * distance;
        int ecx = eye.getBlockX() >> 4;
        int ecz = eye.getBlockZ() >> 4;
        int cr = (distance >> 4) + 1;
        for (Map.Entry<Long, Set<Long>> en : v.hiddenBlocks.entrySet()) {
            long ck = en.getKey();
            if (Math.abs(Viewer.keyX(ck) - ecx) > cr || Math.abs(Viewer.keyZ(ck) - ecz) > cr) {
                continue;
            }
            for (long pos : en.getValue().toArray(new Long[0])) {
                double dx = Viewer.blockX(pos) + 0.5 - eye.getX();
                double dy = Viewer.blockY(pos) + 0.5 - eye.getY();
                double dz = Viewer.blockZ(pos) + 0.5 - eye.getZ();
                if (dx * dx + dy * dy + dz * dz <= d2) {
                    reveal(p, v, pos);
                }
            }
        }
    }

    private void reveal(Player p, Viewer v, long pos) {
        Set<Long> set = v.hiddenBlocks.get(Viewer.chunkKey(Viewer.blockX(pos) >> 4, Viewer.blockZ(pos) >> 4));
        if (set == null || !set.remove(pos)) {
            return;
        }
        World w = p.getWorld();
        Block b = w.getBlockAt(Viewer.blockX(pos), Viewer.blockY(pos), Viewer.blockZ(pos));
        Location loc = b.getLocation();
        p.sendBlockChange(loc, b.getBlockData());
        BlockState st = b.getState();
        if (st instanceof TileState tile) {
            p.sendBlockUpdate(loc, tile);
        }
        engine.stats.blockEntitiesRevealed.increment();
    }

    /**
     * Line of sight from an eye position to a block: true if one of the block's centre or the three face centres that
     * face the eye can be reached without passing through an opaque block.
     */
    boolean visible(World w, double ex, double ey, double ez, int bx, int by, int bz) {
        double[][] targets = {
                {bx + 0.5, by + 0.5, bz + 0.5},
                {ex < bx + 0.5 ? bx + 0.02 : bx + 0.98, by + 0.5, bz + 0.5},
                {bx + 0.5, ey < by + 0.5 ? by + 0.02 : by + 0.98, bz + 0.5},
                {bx + 0.5, by + 0.5, ez < bz + 0.5 ? bz + 0.02 : bz + 0.98},
        };
        for (double[] t : targets) {
            engine.stats.raycasts.increment();
            if (clear(w, ex, ey, ez, t[0], t[1], t[2], bx, by, bz)) {
                return true;
            }
        }
        return false;
    }

    /** Voxel walk (Amanatides and Woo) from the eye to a point; the start and target blocks never block. */
    private boolean clear(World w, double x0, double y0, double z0, double x1, double y1, double z1, int tx, int ty, int tz) {
        int x = (int) Math.floor(x0);
        int y = (int) Math.floor(y0);
        int z = (int) Math.floor(z0);
        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;
        int sx = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int sy = dy > 0 ? 1 : dy < 0 ? -1 : 0;
        int sz = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        double tdx = sx == 0 ? Double.MAX_VALUE : Math.abs(1 / dx);
        double tdy = sy == 0 ? Double.MAX_VALUE : Math.abs(1 / dy);
        double tdz = sz == 0 ? Double.MAX_VALUE : Math.abs(1 / dz);
        double tmx = sx == 0 ? Double.MAX_VALUE : (sx > 0 ? x + 1 - x0 : x0 - x) * tdx;
        double tmy = sy == 0 ? Double.MAX_VALUE : (sy > 0 ? y + 1 - y0 : y0 - y) * tdy;
        double tmz = sz == 0 ? Double.MAX_VALUE : (sz > 0 ? z + 1 - z0 : z0 - z) * tdz;
        int lastCx = Integer.MIN_VALUE;
        int lastCz = Integer.MIN_VALUE;
        for (int steps = 0; steps < 400; steps++) {
            if (tmx < tmy && tmx < tmz) {
                if (tmx > 1) {
                    break;
                }
                x += sx;
                tmx += tdx;
            } else if (tmy < tmz) {
                if (tmy > 1) {
                    break;
                }
                y += sy;
                tmy += tdy;
            } else {
                if (tmz > 1) {
                    break;
                }
                z += sz;
                tmz += tdz;
            }
            if (x == tx && y == ty && z == tz) {
                return true;
            }
            if (y < w.getMinHeight() || y >= w.getMaxHeight()) {
                continue;
            }
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != lastCx || cz != lastCz) {
                if (!w.isChunkLoaded(cx, cz)) {
                    return false;
                }
                lastCx = cx;
                lastCz = cz;
            }
            if (occluding[w.getBlockAt(x, y, z).getType().ordinal()]) {
                return false;
            }
        }
        return true;
    }
}
