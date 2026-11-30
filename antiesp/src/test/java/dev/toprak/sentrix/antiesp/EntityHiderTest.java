package dev.toprak.sentrix.antiesp;

import org.bukkit.Location;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Pig;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bug of the closed-source plugin: a hidden mob must come back when the player goes underground. */
class EntityHiderTest {

    private ServerMock server;
    private Plugin plugin;
    private Engine engine;
    private EntityHider hider;
    private WorldMock world;
    private final List<String> warnings = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("Sentrix");
        world = server.addSimpleWorld("world");
        engine = new Engine(AntiEspSettings.parse(AntiEspSettingsTest.bundled(), w -> { }), null);
        hider = new EntityHider(engine, server, plugin, warnings::add);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock viewerAt(double y) {
        PlayerMock p = server.addPlayer();
        p.teleport(new Location(world, 0.5, y, 0.5));
        Viewer v = engine.viewer(p.getUniqueId());
        v.worldId = world.getUID();
        v.deepWorld = true;
        v.revealed = y < engine.settings.revealBelowY();
        return p;
    }

    @Test
    void deepPigIsHiddenFromSurfacePlayerAndShownWhenHeGoesDown() {
        PlayerMock p = viewerAt(70);
        Pig pig = (Pig) world.spawnEntity(new Location(world, 5, -30, 5), EntityType.PIG);
        hider.cycle();
        assertFalse(p.canSee(pig), "pig below Y 0 must be hidden from a surface player");
        assertEquals(1, hider.hiddenCount());

        engine.viewer(p.getUniqueId()).revealed = true;
        hider.refreshViewer(p);
        assertTrue(p.canSee(pig), "pig must be visible again once the player is underground");
        assertEquals(0, hider.hiddenCount());

        engine.viewer(p.getUniqueId()).revealed = false;
        hider.refreshViewer(p);
        assertFalse(p.canSee(pig), "and hidden again after coming back up");
    }

    @Test
    void pigThatClimbsAboveTheLimitIsShown() {
        PlayerMock p = viewerAt(70);
        Pig pig = (Pig) world.spawnEntity(new Location(world, 5, -30, 5), EntityType.PIG);
        hider.cycle();
        assertFalse(p.canSee(pig));
        pig.teleport(new Location(world, 5, 10, 5));
        hider.cycle();
        assertTrue(p.canSee(pig));
    }

    @Test
    void surfaceMobsAndBypassViewersAreLeftAlone() {
        PlayerMock p = viewerAt(70);
        Pig surface = (Pig) world.spawnEntity(new Location(world, 5, 64, 5), EntityType.PIG);
        Pig deep = (Pig) world.spawnEntity(new Location(world, 5, -30, 5), EntityType.PIG);
        engine.viewer(p.getUniqueId()).bypass = true;
        hider.cycle();
        assertTrue(p.canSee(surface));
        assertTrue(p.canSee(deep));
    }

    @Test
    void deadPigIsForgottenAndShowAllRestoresEverything() {
        PlayerMock p = viewerAt(70);
        Pig a = (Pig) world.spawnEntity(new Location(world, 5, -30, 5), EntityType.PIG);
        Pig b = (Pig) world.spawnEntity(new Location(world, 8, -30, 8), EntityType.PIG);
        hider.cycle();
        assertEquals(2, hider.hiddenCount());
        a.remove();
        hider.cycle();
        assertEquals(1, hider.hiddenCount());
        hider.showAll();
        assertTrue(p.canSee(b));
        assertEquals(0, hider.hiddenCount());
    }

    @Test
    void ourHidesDoNotMixWithTheCorePluginsHides() {
        PlayerMock p = viewerAt(70);
        PlayerMock staff = server.addPlayer();
        staff.teleport(new Location(world, 3, -30, 3));
        p.hidePlayer(plugin, staff); // e.g. Sentrix spectate
        hider.targetMoved(staff, staff.getLocation());
        assertFalse(p.canSee(staff));
        // staff comes up: anti-ESP shows it again, but the spectate hide must stay
        staff.teleport(new Location(world, 3, 70, 3));
        hider.cycle();
        assertFalse(p.canSee(staff), "the core's own hide must survive our show");
        p.showPlayer(plugin, staff);
        assertTrue(p.canSee(staff));
    }

    @Test
    void visibilityKeyIsItsOwnPluginButDelegates() {
        Plugin key = EntityHider.visibilityKey(plugin);
        // The server looks our key up in its own maps: equality and hash must be the proxy's identity.
        assertNotEquals(key, plugin);
        assertNotEquals(plugin.hashCode(), key.hashCode());
        assertEquals(key, key);
        assertEquals("Sentrix", key.getName());
        assertTrue(key.isEnabled());
    }
}
