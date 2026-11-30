package dev.toprak.sentrix.antiesp;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.LightData;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import org.junit.jupiter.api.Test;

import java.util.BitSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Chunk rewriting on decoded PacketEvents objects, overworld shape (Y -64..319, 24 sections). */
class ChunkMaskerTest {

    private static final int MIN_Y = -64;
    private static final int STONE = 1;
    private static final int DIAMOND_ORE = 4000;
    private static final int MASK = 27000;

    private static Chunk_v1_18 section(int fill) {
        Chunk_v1_18 c = new Chunk_v1_18(ClientVersion.V_1_21_11, 0, 0, PaletteType.CHUNK.create(), PaletteType.BIOME.create());
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    c.getChunkData().set(x, y, z, fill);
                }
            }
        }
        c.setBlockCount(4096);
        return c;
    }

    private static Column column(TileEntity... tiles) {
        BaseChunk[] sections = new BaseChunk[24];
        for (int i = 0; i < sections.length; i++) {
            sections[i] = section(STONE);
        }
        // an "ore" at y -40 (section 1) and one at y 5 (section 4)
        ((Chunk_v1_18) sections[1]).getChunkData().set(3, 8, 3, DIAMOND_ORE);
        ((Chunk_v1_18) sections[4]).getChunkData().set(3, 5, 3, DIAMOND_ORE);
        return new Column(2, -7, true, sections, tiles, Map.of());
    }

    private static TileEntity tile(int lx, int y, int lz) {
        return new TileEntity((byte) ((lx << 4) | lz), (short) y, 0, null);
    }

    @Test
    void everySectionBelowTheLimitBecomesOneMaskBlock() {
        Column col = column();
        int changed = ChunkMasker.maskSections(col, MIN_Y, 0, MASK, null);
        assertEquals(4, changed); // -64..-1 = sections 0..3
        for (int i = 0; i < 4; i++) {
            Chunk_v1_18 s = (Chunk_v1_18) col.getChunks()[i];
            assertInstanceOf(SingletonPalette.class, s.getChunkData().palette);
            assertNull(s.getChunkData().storage);
            assertEquals(MASK, s.getBlockId(3, 8, 3));
            assertEquals(4096, s.getBlockCount());
        }
        Chunk_v1_18 above = (Chunk_v1_18) col.getChunks()[4];
        assertEquals(DIAMOND_ORE, above.getBlockId(3, 5, 3));
        assertEquals(STONE, above.getBlockId(0, 0, 0));
    }

    @Test
    void limitAtTheBottomOfTheWorldChangesNothing() {
        Column col = column();
        assertEquals(0, ChunkMasker.maskSections(col, MIN_Y, MIN_Y, MASK, null));
        assertEquals(DIAMOND_ORE, col.getChunks()[1].getBlockId(3, 8, 3));
    }

    @Test
    void blockEntitiesBelowTheLimitAreDropped() {
        TileEntity deepChest = tile(1, -30, 2);
        TileEntity surfaceChest = tile(4, 70, 5);
        TileEntity atLimit = tile(0, 0, 0);
        TileEntity[] tiles = {deepChest, surfaceChest, atLimit};
        TileEntity[] kept = ChunkMasker.dropTilesBelow(tiles, 0);
        assertArrayEquals(new TileEntity[]{surfaceChest, atLimit}, kept);
        assertSame(tiles, ChunkMasker.dropTilesBelow(tiles, -64));

        Column col = column(tiles);
        Column copy = ChunkMasker.withTiles(col, kept);
        assertEquals(2, copy.getTileEntities().length);
        assertEquals(col.getX(), copy.getX());
        assertEquals(col.getZ(), copy.getZ());
        assertSame(col.getChunks()[5], copy.getChunks()[5]);
        assertTrue(copy.hasHeightMaps());
        assertSame(col, ChunkMasker.withTiles(col, col.getTileEntities()));
    }

    private static byte[] lit(int value) {
        byte[] b = new byte[2048];
        java.util.Arrays.fill(b, (byte) ((value << 4) | value));
        return b;
    }

    @Test
    void lightBelowTheLimitBecomesDark() {
        // light sections: index 0 = below the world, 1..24 = block sections, 25 = above
        BitSet sky = new BitSet();
        BitSet block = new BitSet();
        sky.set(0, 26);
        block.set(2); // torch light at section index 1 (y -48..-33)
        block.set(6); // torch light at y 16..31
        byte[][] skyArrays = new byte[26][];
        for (int i = 0; i < 26; i++) {
            skyArrays[i] = lit(15);
        }
        byte[][] blockArrays = {lit(14), lit(12)};
        LightData light = new LightData(false, block, sky, new BitSet(), new BitSet(), 26, 2, skyArrays, blockArrays);

        assertTrue(ChunkMasker.maskLight(light, MIN_Y, 0, 26));
        // sky: indices 0..4 (y < 0) dark, 5.. kept
        for (int li = 0; li <= 4; li++) {
            assertFalse(light.getSkyLightMask().get(li), "sky " + li);
            assertTrue(light.getEmptySkyLightMask().get(li), "empty sky " + li);
        }
        assertTrue(light.getSkyLightMask().get(5));
        assertEquals(21, light.getSkyLightCount());
        assertEquals(21, light.getSkyLightArray().length);
        // block: the deep torch is gone, the one above stays
        assertFalse(light.getBlockLightMask().get(2));
        assertTrue(light.getEmptyBlockLightMask().get(2));
        assertTrue(light.getBlockLightMask().get(6));
        assertEquals(1, light.getBlockLightCount());
        assertEquals((byte) 0xCC, light.getBlockLightArray()[0][100]);
    }

    @Test
    void partialLightSectionIsZeroedBelowTheLimitOnly() {
        BitSet block = new BitSet();
        block.set(5); // y 0..15
        LightData light = new LightData(false, block, new BitSet(), new BitSet(), new BitSet(), 0, 1,
                new byte[0][], new byte[][]{lit(15)});
        assertTrue(ChunkMasker.maskLight(light, MIN_Y, 4, 26));
        byte[] arr = light.getBlockLightArray()[0];
        // y 0..3 -> bytes 0..511 zero, y 4.. untouched
        assertEquals(0, arr[0]);
        assertEquals(0, arr[511]);
        assertEquals((byte) 0xFF, arr[512]);
    }
}
