package dev.toprak.sentrix.antiesp;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewerTest {

    private final AntiEspSettings s = AntiEspSettings.parse(AntiEspSettingsTest.bundled(), w -> { });

    @Test
    void surfacePlayersGetMaskedChunksEverywhere() {
        Viewer v = new Viewer(UUID.randomUUID());
        v.deepWorld = true;
        assertTrue(v.wantsMasked(s, 0, 0));
        assertTrue(v.wantsMasked(s, 100, -100));
    }

    @Test
    void undergroundPlayersGetRealChunksInsideTheRadiusOnly() {
        Viewer v = new Viewer(UUID.randomUUID());
        v.revealed = true;
        v.chunkX = 10;
        v.chunkZ = -3;
        assertFalse(v.wantsMasked(s, 10, -3));
        assertFalse(v.wantsMasked(s, 18, -11));
        assertTrue(v.wantsMasked(s, 19, -3));
        assertTrue(v.wantsMasked(s, 10, 6));
    }

    @Test
    void radiusZeroRevealsEverything() {
        AntiEspSettings all = AntiEspSettings.parse(withRadius(0), w -> { });
        Viewer v = new Viewer(UUID.randomUUID());
        v.revealed = true;
        assertFalse(v.wantsMasked(all, 1000, 1000));
    }

    private static org.bukkit.configuration.file.YamlConfiguration withRadius(int r) {
        var c = AntiEspSettingsTest.bundled();
        c.set("deep-mask.reveal-radius-chunks", r);
        return c;
    }

    @Test
    void bypassAndUnmaskedWorldsNeverMask() {
        Viewer v = new Viewer(UUID.randomUUID());
        v.bypass = true;
        assertFalse(v.wantsMasked(s, 0, 0));
        v.bypass = false;
        v.deepWorld = false;
        assertFalse(v.wantsMasked(s, 0, 0));
    }

    @Test
    void keysRoundTripForNegativeCoordinates() {
        long k = Viewer.chunkKey(-5, 123456);
        assertEquals(-5, Viewer.keyX(k));
        assertEquals(123456, Viewer.keyZ(k));
        for (int[] p : new int[][]{{-30000000, -64, 29999999}, {0, 0, 0}, {-1, 319, -1}, {12, -2048 + 1, -7}}) {
            long b = Viewer.blockKey(p[0], p[1], p[2]);
            assertEquals(p[0], Viewer.blockX(b));
            assertEquals(p[1], Viewer.blockY(b));
            assertEquals(p[2], Viewer.blockZ(b));
        }
    }
}
