package dev.toprak.sentrix.antiesp;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What one player is allowed to see, plus what the client was actually sent. The volatile fields are written on the
 * main thread and read by packet threads; {@link #sent} is written by packet threads.
 */
final class Viewer {

    final UUID id;
    /** World the player is in; {@code null} until the main thread saw the player. */
    volatile UUID worldId;
    /** The deep mask applies in the current world. Starts true: unknown players get masked chunks (fail closed). */
    volatile boolean deepWorld = true;
    /** Block entities are hidden in the current world. */
    volatile boolean beWorld = true;
    volatile boolean bypass;
    /** Underground: chunks near the player are sent unmasked. */
    volatile boolean revealed;
    volatile int chunkX;
    volatile int chunkZ;
    /** Eye position, for the block entity distance check on packet threads. */
    volatile double eyeX;
    volatile double eyeY;
    volatile double eyeZ;

    /** Chunks the client has, and whether they were sent masked (true) or real (false). */
    final Map<Long, Boolean> sent = new ConcurrentHashMap<>();
    /** Chunks sent with old settings (mask block or limit changed): re-send even if the masked flag matches. */
    final Set<Long> stale = ConcurrentHashMap.newKeySet();
    /** Hidden block entity positions per chunk (packed block positions). */
    final Map<Long, Set<Long>> hiddenBlocks = new ConcurrentHashMap<>();
    /** Players whose next "remove from tab list" packet is ours and must be dropped. */
    final Set<UUID> tabKeep = ConcurrentHashMap.newKeySet();

    // main thread only
    long aboveSinceTick = -1;
    final LinkedHashSet<Long> queue = new LinkedHashSet<>();
    double lastY = Double.NaN;

    Viewer(UUID id) {
        this.id = id;
    }

    /**
     * @param s  settings
     * @param cx chunk x
     * @param cz chunk z
     * @return whether a chunk sent now must be masked for this player
     */
    boolean wantsMasked(AntiEspSettings s, int cx, int cz) {
        if (!s.deepEnabled() || !deepWorld || bypass) {
            return false;
        }
        if (!revealed) {
            return true;
        }
        int r = s.revealRadiusChunks();
        return r > 0 && Math.max(Math.abs(cx - chunkX), Math.abs(cz - chunkZ)) > r;
    }

    int hiddenBlockCount() {
        int n = 0;
        for (Set<Long> s : hiddenBlocks.values()) {
            n += s.size();
        }
        return n;
    }

    static long chunkKey(int x, int z) {
        return (x & 0xffffffffL) | ((z & 0xffffffffL) << 32);
    }

    static int keyX(long key) {
        return (int) key;
    }

    static int keyZ(long key) {
        return (int) (key >>> 32);
    }

    /** Packs a block position like vanilla BlockPos#asLong (26 bits x, 12 bits y, 26 bits z). */
    static long blockKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    static int blockX(long k) {
        return (int) (k >> 38);
    }

    static int blockY(long k) {
        return (int) (k << 52 >> 52);
    }

    static int blockZ(long k) {
        return (int) (k << 26 >> 38);
    }
}
