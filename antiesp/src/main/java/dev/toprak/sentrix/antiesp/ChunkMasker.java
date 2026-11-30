package dev.toprak.sentrix.antiesp;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.LightData;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * Rewrites a decoded chunk column so that everything below a Y level is one mask block: block sections, block
 * entities and light. Works on PacketEvents' decoded objects; never touches the server world.
 */
final class ChunkMasker {

    private ChunkMasker() {
    }

    /**
     * Replaces every block below {@code hideY} with the mask block.
     *
     * @param col       decoded column (sections are changed in place)
     * @param minY      lowest block Y of the dimension
     * @param hideY     blocks with y &lt; hideY are masked
     * @param maskId    global block state id of the mask block (server protocol)
     * @param maskState the same state, used for sections that are only partly below hideY; may be null if hideY is a
     *                  multiple of 16 away from minY
     * @return number of sections changed
     */
    static int maskSections(Column col, int minY, int hideY, int maskId, WrappedBlockState maskState) {
        BaseChunk[] sections = col.getChunks();
        int changed = 0;
        for (int i = 0; i < sections.length; i++) {
            int base = minY + (i << 4);
            if (base >= hideY) {
                break;
            }
            if (!(sections[i] instanceof Chunk_v1_18 section)) {
                continue;
            }
            if (base + 16 <= hideY) {
                DataPalette data = section.getChunkData();
                data.palette = new SingletonPalette(maskId);
                data.storage = null;
                section.setBlockCount(4096);
                section.setFluidCount(0);
            } else {
                int top = hideY - base;
                for (int y = 0; y < top; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            section.set(x, y, z, maskState);
                        }
                    }
                }
            }
            changed++;
        }
        return changed;
    }

    /**
     * @param tiles block entities of the column
     * @param hideY block entities with y &lt; hideY are dropped
     * @return the remaining block entities, or the same array when nothing was dropped
     */
    static TileEntity[] dropTilesBelow(TileEntity[] tiles, int hideY) {
        // getYShort(): the 1.18+ field (getY() asks the PacketEvents API for the server version on every call)
        int keep = 0;
        for (TileEntity t : tiles) {
            if (t.getYShort() >= hideY) {
                keep++;
            }
        }
        if (keep == tiles.length) {
            return tiles;
        }
        TileEntity[] out = new TileEntity[keep];
        int i = 0;
        for (TileEntity t : tiles) {
            if (t.getYShort() >= hideY) {
                out[i++] = t;
            }
        }
        return out;
    }

    /**
     * @param col   the column
     * @param tiles the new block entity list
     * @return a copy of the column with other block entities (sections and heightmaps are shared)
     */
    static Column withTiles(Column col, TileEntity[] tiles) {
        if (tiles == col.getTileEntities()) {
            return col;
        }
        return new Column(col.getX(), col.getZ(), col.isFullChunk(), col.getChunks(), tiles, col.getHeightmaps());
    }

    /**
     * Light sections below hideY become "all dark": a solid mask has no light inside, and torch light down there would
     * otherwise show where caves and bases are.
     *
     * @param light         light data of a chunk or light update packet (changed in place)
     * @param minY          lowest block Y of the dimension
     * @param hideY         mask limit
     * @param lightSections number of light sections (block sections + 2)
     * @return whether anything changed
     */
    static boolean maskLight(LightData light, int minY, int hideY, int lightSections) {
        if (light == null) {
            return false;
        }
        boolean a = maskNibbles(light, true, minY, hideY, lightSections);
        boolean b = maskNibbles(light, false, minY, hideY, lightSections);
        return a || b;
    }

    private static boolean maskNibbles(LightData light, boolean sky, int minY, int hideY, int lightSections) {
        BitSet mask = sky ? light.getSkyLightMask() : light.getBlockLightMask();
        BitSet empty = sky ? light.getEmptySkyLightMask() : light.getEmptyBlockLightMask();
        byte[][] arrays = sky ? light.getSkyLightArray() : light.getBlockLightArray();
        if (mask == null || empty == null || arrays == null) {
            return false;
        }
        boolean changed = false;
        List<byte[]> out = new ArrayList<>(arrays.length);
        BitSet newMask = new BitSet();
        int idx = 0;
        for (int li = mask.nextSetBit(0); li >= 0; li = mask.nextSetBit(li + 1)) {
            byte[] arr = idx < arrays.length ? arrays[idx] : null;
            idx++;
            int base = minY + (li - 1) * 16;
            if (base + 16 <= hideY) {
                empty.set(li);
                changed = true;
                continue;
            }
            if (base < hideY && arr != null && arr.length == 2048) {
                arr = arr.clone();
                Arrays.fill(arr, 0, (hideY - base) * 128, (byte) 0);
                changed = true;
            }
            newMask.set(li);
            out.add(arr);
        }
        // Sections fully below the mask without data in this packet: mark them dark too.
        for (int li = 0; li < lightSections; li++) {
            int base = minY + (li - 1) * 16;
            if (base + 16 > hideY) {
                break;
            }
            if (!empty.get(li)) {
                empty.set(li);
                changed = true;
            }
        }
        if (!changed) {
            return false;
        }
        byte[][] result = out.toArray(new byte[0][]);
        mask.clear();
        mask.or(newMask);
        if (sky) {
            light.setSkyLightArray(result);
            light.setSkyLightCount(result.length);
        } else {
            light.setBlockLightArray(result);
            light.setBlockLightCount(result.length);
        }
        return true;
    }
}
