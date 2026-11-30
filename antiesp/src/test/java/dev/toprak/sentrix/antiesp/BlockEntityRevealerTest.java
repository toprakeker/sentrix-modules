package dev.toprak.sentrix.antiesp;

import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Line of sight through the server's blocks. */
class BlockEntityRevealerTest {

    private ServerMock server;
    private WorldMock world;
    private BlockEntityRevealer revealer;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = new WorldMock(Material.AIR, -64, 320, 0);
        server.addWorld(world);
        for (int cx = -1; cx <= 2; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                world.loadChunk(cx, cz);
            }
        }
        revealer = new BlockEntityRevealer(new Engine(AntiEspSettings.parse(AntiEspSettingsTest.bundled(), w -> { }), null),
                server);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void openAirIsVisibleAndAStoneWallBlocksIt() {
        world.getBlockAt(20, 64, 0).setType(Material.CHEST);
        assertTrue(revealer.visible(world, 0.5, 65.62, 0.5, 20, 64, 0));
        for (int y = 55; y < 75; y++) {
            for (int z = -10; z <= 10; z++) {
                world.getBlockAt(10, y, z).setType(Material.STONE);
            }
        }
        assertFalse(revealer.visible(world, 0.5, 65.62, 0.5, 20, 64, 0));
    }

    @Test
    void glassAndOtherChestsDoNotBlockSight() {
        for (int y = 55; y < 75; y++) {
            for (int z = -10; z <= 10; z++) {
                world.getBlockAt(10, y, z).setType(Material.GLASS);
            }
        }
        world.getBlockAt(15, 64, 0).setType(Material.CHEST);
        assertTrue(revealer.visible(world, 0.5, 64.5, 0.5, 20, 64, 0));
    }

    @Test
    void aGapInTheWallIsEnough() {
        for (int y = 55; y < 75; y++) {
            for (int z = -10; z <= 10; z++) {
                world.getBlockAt(10, y, z).setType(Material.STONE);
            }
        }
        world.getBlockAt(10, 64, 0).setType(Material.AIR);
        assertTrue(revealer.visible(world, 0.5, 64.5, 0.5, 20, 64, 0));
    }
}
