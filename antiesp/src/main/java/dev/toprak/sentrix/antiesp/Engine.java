package dev.toprak.sentrix.antiesp;

import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** State shared by the packet listener (netty threads) and the main-thread parts. */
final class Engine {

    /** A chunk of one world. */
    record ChunkRef(UUID world, long key) {
    }

    /** Mask block as a block state of the server's protocol version. */
    record MaskBlock(int id, WrappedBlockState state, int airId) {
    }

    /** How long a chunk re-send by this module stays recognisable to the packet listener. */
    static final long TOKEN_MILLIS = 2000;

    volatile AntiEspSettings settings;
    volatile MaskBlock mask;
    final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    final Map<ChunkRef, Long> resendTokens = new ConcurrentHashMap<>();
    final Stats stats = new Stats();

    Engine(AntiEspSettings settings, MaskBlock mask) {
        this.settings = settings;
        this.mask = mask;
    }

    Viewer viewer(UUID id) {
        return viewers.computeIfAbsent(id, Viewer::new);
    }

    /**
     * @param ref chunk
     * @return whether this module re-sent the chunk a moment ago
     */
    boolean isOurResend(ChunkRef ref) {
        Long until = resendTokens.get(ref);
        return until != null && until >= System.currentTimeMillis();
    }

    void pruneTokens() {
        long now = System.currentTimeMillis();
        resendTokens.values().removeIf(t -> t < now);
    }
}
