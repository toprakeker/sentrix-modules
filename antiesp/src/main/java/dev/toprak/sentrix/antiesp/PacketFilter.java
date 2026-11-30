package dev.toprak.sentrix.antiesp;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.LightData;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockAction;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockBreakAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUnloadChunk;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateLight;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Outgoing packet filter (netty threads). Chunks below the mask limit are rewritten for players on the surface;
 * block, light, sound and block entity updates inside masked areas are dropped; far block entities are hidden.
 */
final class PacketFilter implements PacketListener {

    private final Engine engine;
    private final BlockEntityMasker blockEntities;
    private final Logger logger;
    private volatile long lastErrorLog;

    PacketFilter(Engine engine, BlockEntityMasker blockEntities, Logger logger) {
        this.engine = engine;
        this.blockEntities = blockEntities;
        this.logger = logger;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        PacketTypeCommon type = event.getPacketType();
        if (!(type instanceof PacketType.Play.Server server)) {
            return;
        }
        User user = event.getUser();
        UUID id = user == null ? null : user.getUUID();
        if (id == null) {
            return;
        }
        try {
            switch (server) {
                case CHUNK_DATA -> chunk(event, user, engine.viewer(id));
                case UNLOAD_CHUNK -> unload(event, id);
                case JOIN_GAME, RESPAWN -> forgetAll(id);
                case BLOCK_CHANGE -> blockChange(event, id);
                case MULTI_BLOCK_CHANGE -> multiBlockChange(event, id);
                case BLOCK_ENTITY_DATA -> {
                    Vector3i p = new WrapperPlayServerBlockEntityData(event).getPosition();
                    dropIf(event, id, p.getX(), p.getY(), p.getZ(), true);
                }
                case BLOCK_ACTION -> {
                    Vector3i p = new WrapperPlayServerBlockAction(event).getBlockPosition();
                    dropIf(event, id, p.getX(), p.getY(), p.getZ(), true);
                }
                case BLOCK_BREAK_ANIMATION -> {
                    Vector3i p = new WrapperPlayServerBlockBreakAnimation(event).getBlockPosition();
                    dropIf(event, id, p.getX(), p.getY(), p.getZ(), false);
                }
                case EFFECT -> {
                    Vector3i p = new WrapperPlayServerEffect(event).getPosition();
                    dropIf(event, id, p.getX(), p.getY(), p.getZ(), false);
                }
                case SOUND_EFFECT -> {
                    Vector3i p = new WrapperPlayServerSoundEffect(event).getEffectPosition();
                    dropIf(event, id, p.getX() >> 3, p.getY() >> 3, p.getZ() >> 3, false);
                }
                case UPDATE_LIGHT -> light(event, user, id);
                case PLAYER_INFO_REMOVE -> infoRemove(event, id);
                default -> {
                }
            }
        } catch (RuntimeException | LinkageError e) {
            engine.stats.errors.increment();
            long now = System.currentTimeMillis();
            if (now - lastErrorLog > 60_000) {
                lastErrorLog = now;
                logger.log(Level.WARNING, "Packet " + server + " could not be filtered (sent unchanged); further errors "
                        + "are counted in /sentrix antiesp status for a minute", e);
            }
        }
    }

    private void chunk(PacketSendEvent event, User user, Viewer v) {
        long start = System.nanoTime();
        AntiEspSettings s = engine.settings;
        Engine.MaskBlock mask = engine.mask;
        WrapperPlayServerChunkData w = new WrapperPlayServerChunkData(event);
        Column col = w.getColumn();
        int cx = col.getX();
        int cz = col.getZ();
        long key = Viewer.chunkKey(cx, cz);
        int minY = user.getMinWorldHeight();
        boolean masked = v.wantsMasked(s, cx, cz) && s.hideBelowY() > minY;

        UUID world = v.worldId;
        if (world != null && !v.stale.contains(key) && engine.isOurResend(new Engine.ChunkRef(world, key))) {
            Boolean have = v.sent.get(key);
            if (have != null && have == masked) {
                // Our re-send was meant for another player; this client already has the right version.
                event.setCancelled(true);
                engine.stats.resendsSkipped.increment();
                return;
            }
        }
        boolean changed = false;
        if (masked) {
            ChunkMasker.maskSections(col, minY, s.hideBelowY(), mask.id(), mask.state());
            col = ChunkMasker.withTiles(col, ChunkMasker.dropTilesBelow(col.getTileEntities(), s.hideBelowY()));
            ChunkMasker.maskLight(w.getLightData(), minY, s.hideBelowY(), col.getChunks().length + 2);
            changed = true;
        }
        ClientVersion version = event.getServerVersion().toClientVersion();
        Column after = blockEntities.process(v, col, minY, version, s, mask.airId());
        if (after != col) {
            col = after;
            changed = true;
        }
        if (changed) {
            w.setColumn(col);
            event.markForReEncode(true);
        }
        v.sent.put(key, masked);
        v.stale.remove(key);
        (masked ? engine.stats.chunksMasked : engine.stats.chunksReal).increment();
        engine.stats.maskNanos.add(System.nanoTime() - start);
    }

    private void unload(PacketSendEvent event, UUID id) {
        Viewer v = engine.viewers.get(id);
        if (v == null) {
            return;
        }
        WrapperPlayServerUnloadChunk w = new WrapperPlayServerUnloadChunk(event);
        long key = Viewer.chunkKey(w.getChunkX(), w.getChunkZ());
        v.sent.remove(key);
        v.stale.remove(key);
        v.hiddenBlocks.remove(key);
    }

    private void forgetAll(UUID id) {
        Viewer v = engine.viewers.get(id);
        if (v != null) {
            // The client drops every chunk when it joins or changes/reloads its world.
            v.sent.clear();
            v.stale.clear();
            v.hiddenBlocks.clear();
        }
    }

    /** True if the client got the chunk of this block masked and the block is below the limit. */
    private boolean insideMask(Viewer v, int x, int y, int z) {
        return y < engine.settings.hideBelowY() && Boolean.TRUE.equals(v.sent.get(Viewer.chunkKey(x >> 4, z >> 4)));
    }

    private boolean hiddenBlock(Viewer v, int x, int y, int z) {
        java.util.Set<Long> set = v.hiddenBlocks.get(Viewer.chunkKey(x >> 4, z >> 4));
        return set != null && set.contains(Viewer.blockKey(x, y, z));
    }

    private void dropIf(PacketSendEvent event, UUID id, int x, int y, int z, boolean alsoHiddenBlock) {
        Viewer v = engine.viewers.get(id);
        if (v == null) {
            return;
        }
        if (insideMask(v, x, y, z) || (alsoHiddenBlock && hiddenBlock(v, x, y, z))) {
            event.setCancelled(true);
            engine.stats.packetsDropped.increment();
        }
    }

    private void blockChange(PacketSendEvent event, UUID id) {
        Viewer v = engine.viewers.get(id);
        if (v == null) {
            return;
        }
        Vector3i p = new WrapperPlayServerBlockChange(event).getBlockPosition();
        if (insideMask(v, p.getX(), p.getY(), p.getZ())) {
            event.setCancelled(true);
            engine.stats.packetsDropped.increment();
            return;
        }
        forgetHidden(v, p.getX(), p.getY(), p.getZ());
    }

    /** The server sent the real block for a hidden position (changed, or revealed by us): it is no longer hidden. */
    private void forgetHidden(Viewer v, int x, int y, int z) {
        Set<Long> set = v.hiddenBlocks.get(Viewer.chunkKey(x >> 4, z >> 4));
        if (set != null) {
            set.remove(Viewer.blockKey(x, y, z));
        }
    }

    private void multiBlockChange(PacketSendEvent event, UUID id) {
        Viewer v = engine.viewers.get(id);
        if (v == null) {
            return;
        }
        WrapperPlayServerMultiBlockChange w = new WrapperPlayServerMultiBlockChange(event);
        Vector3i sec = w.getChunkPosition();
        int hideY = engine.settings.hideBelowY();
        boolean chunkMasked = Boolean.TRUE.equals(v.sent.get(Viewer.chunkKey(sec.getX(), sec.getZ())));
        boolean touchesMask = chunkMasked && (sec.getY() << 4) < hideY;
        if (touchesMask && (sec.getY() << 4) + 16 <= hideY) {
            event.setCancelled(true);
            engine.stats.packetsDropped.increment();
            return;
        }
        WrapperPlayServerMultiBlockChange.EncodedBlock[] blocks = w.getBlocks();
        List<WrapperPlayServerMultiBlockChange.EncodedBlock> keep = touchesMask ? new ArrayList<>(blocks.length) : null;
        for (WrapperPlayServerMultiBlockChange.EncodedBlock b : blocks) {
            if (touchesMask && b.getY() < hideY) {
                continue;
            }
            forgetHidden(v, b.getX(), b.getY(), b.getZ());
            if (keep != null) {
                keep.add(b);
            }
        }
        if (keep != null && keep.size() != blocks.length) {
            if (keep.isEmpty()) {
                event.setCancelled(true);
            } else {
                w.setBlocks(keep.toArray(new WrapperPlayServerMultiBlockChange.EncodedBlock[0]));
                event.markForReEncode(true);
            }
            engine.stats.packetsDropped.increment();
        }
    }

    private void light(PacketSendEvent event, User user, UUID id) {
        Viewer v = engine.viewers.get(id);
        if (v == null) {
            return;
        }
        WrapperPlayServerUpdateLight w = new WrapperPlayServerUpdateLight(event);
        if (!Boolean.TRUE.equals(v.sent.get(Viewer.chunkKey(w.getX(), w.getZ())))) {
            return;
        }
        LightData data = w.getLightData();
        int sections = user.getTotalWorldHeight() >> 4;
        if (ChunkMasker.maskLight(data, user.getMinWorldHeight(), engine.settings.hideBelowY(), sections + 2)) {
            w.setLightData(data);
            event.markForReEncode(true);
        }
    }

    private void infoRemove(PacketSendEvent event, UUID id) {
        Viewer v = engine.viewers.get(id);
        if (v == null || v.tabKeep.isEmpty()) {
            return;
        }
        WrapperPlayServerPlayerInfoRemove w = new WrapperPlayServerPlayerInfoRemove(event);
        List<UUID> ids = w.getProfileIds();
        List<UUID> keep = new ArrayList<>(ids.size());
        for (UUID u : ids) {
            if (!v.tabKeep.remove(u)) {
                keep.add(u);
            }
        }
        if (keep.size() == ids.size()) {
            return;
        }
        if (keep.isEmpty()) {
            event.setCancelled(true);
        } else {
            w.setProfileIds(keep);
            event.markForReEncode(true);
        }
    }
}
