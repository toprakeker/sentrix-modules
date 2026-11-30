package dev.toprak.sentrix.antiesp;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Packet side of block entity hiding: in a chunk packet, chests/barrels/... farther away than the reveal distance are
 * replaced by a neighbour-like block (air if they touch air, else the block below), and their block entity data is
 * dropped. The main thread reveals them again ({@link BlockEntityRevealer}).
 */
final class BlockEntityMasker {

    private final Map<Integer, Boolean> hiddenTypeCache = new ConcurrentHashMap<>();
    private final Map<Integer, Boolean> airCache = new ConcurrentHashMap<>();

    void clearCache() {
        hiddenTypeCache.clear();
    }

    /**
     * @param v       viewer
     * @param col     decoded column (sections are changed in place)
     * @param minY    lowest block Y of the dimension
     * @param version protocol version of the block ids
     * @param s       settings
     * @param airId   global id of air
     * @return the column to send (a copy when block entities were dropped)
     */
    Column process(Viewer v, Column col, int minY, ClientVersion version, AntiEspSettings s, int airId) {
        long ck = Viewer.chunkKey(col.getX(), col.getZ());
        v.hiddenBlocks.remove(ck);
        TileEntity[] tiles = col.getTileEntities();
        if (!s.blockEntitiesEnabled() || v.bypass || !v.beWorld || tiles.length == 0) {
            return col;
        }
        BaseChunk[] sections = col.getChunks();
        double ex = v.eyeX;
        double ey = v.eyeY;
        double ez = v.eyeZ;
        double r2 = (double) s.blockEntityRevealDistance() * s.blockEntityRevealDistance();
        Set<Long> hidden = null;
        List<TileEntity> keep = null;
        for (int i = 0; i < tiles.length; i++) {
            TileEntity t = tiles[i];
            int lx = (t.getPackedByte() & 0xF0) >> 4;
            int lz = t.getPackedByte() & 0xF;
            int y = t.getYShort();
            int si = (y - minY) >> 4;
            boolean hide = false;
            if (si >= 0 && si < sections.length && sections[si] instanceof Chunk_v1_18 section) {
                int id = section.getBlockId(lx, y & 15, lz);
                if (hiddenType(id, version, s)) {
                    int wx = (col.getX() << 4) + lx;
                    int wz = (col.getZ() << 4) + lz;
                    double dx = wx + 0.5 - ex;
                    double dy = y + 0.5 - ey;
                    double dz = wz + 0.5 - ez;
                    if (dx * dx + dy * dy + dz * dz > r2) {
                        int repl = replacement(sections, minY, lx, y, lz, version, s, airId);
                        section.set(lx, y & 15, lz, WrappedBlockState.getByGlobalId(version, repl, false));
                        if (hidden == null) {
                            hidden = ConcurrentHashMap.newKeySet();
                            keep = new ArrayList<>(tiles.length);
                            for (int j = 0; j < i; j++) {
                                keep.add(tiles[j]);
                            }
                        }
                        hidden.add(Viewer.blockKey(wx, y, wz));
                        hide = true;
                    }
                }
            }
            if (!hide && keep != null) {
                keep.add(t);
            }
        }
        if (hidden == null) {
            return col;
        }
        v.hiddenBlocks.put(ck, hidden);
        return ChunkMasker.withTiles(col, keep.toArray(new TileEntity[0]));
    }

    private boolean hiddenType(int id, ClientVersion version, AntiEspSettings s) {
        return hiddenTypeCache.computeIfAbsent(id, k -> {
            WrappedBlockState st = WrappedBlockState.getByGlobalId(version, k, false);
            return st != null && s.hidesBlockEntity(st.getType().getName());
        });
    }

    private boolean isAir(int id, ClientVersion version) {
        return airCache.computeIfAbsent(id, k -> {
            WrappedBlockState st = WrappedBlockState.getByGlobalId(version, k, false);
            return st == null || st.getType().isAir();
        });
    }

    private int idAt(BaseChunk[] sections, int minY, int lx, int y, int lz) {
        int si = (y - minY) >> 4;
        if (si < 0 || si >= sections.length || sections[si] == null) {
            return -1;
        }
        return sections[si].getBlockId(lx, y & 15, lz);
    }

    /** Air if the block touches air inside this chunk, else the block below (or above), never another hidden block. */
    private int replacement(BaseChunk[] sections, int minY, int lx, int y, int lz, ClientVersion version,
                            AntiEspSettings s, int airId) {
        int[][] around = {{lx, y + 1, lz}, {lx, y - 1, lz}, {lx + 1, y, lz}, {lx - 1, y, lz}, {lx, y, lz + 1}, {lx, y, lz - 1}};
        for (int[] p : around) {
            if (p[0] < 0 || p[0] > 15 || p[2] < 0 || p[2] > 15) {
                continue;
            }
            int id = idAt(sections, minY, p[0], p[1], p[2]);
            if (id >= 0 && isAir(id, version)) {
                return airId;
            }
        }
        for (int dy : new int[]{-1, 1}) {
            int id = idAt(sections, minY, lx, y + dy, lz);
            if (id >= 0 && !hiddenType(id, version, s)) {
                return id;
            }
        }
        return airId;
    }
}
