package dev.toprak.sentrix.antiesp;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AntiEspSettingsTest {

    static YamlConfiguration bundled() {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(
                AntiEspSettingsTest.class.getClassLoader().getResourceAsStream("config.yml"), StandardCharsets.UTF_8));
    }

    @Test
    void bundledDefaultsParseWithoutWarnings() {
        List<String> warnings = new ArrayList<>();
        AntiEspSettings s = AntiEspSettings.parse(bundled(), warnings::add);
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(0, s.hideBelowY());
        assertEquals(20, s.revealBelowY());
        assertEquals(8, s.revealRadiusChunks());
        assertEquals(60, s.remaskDelayTicks());
        assertEquals("minecraft:deepslate", s.maskBlock());
        assertEquals("sentrix.antiesp.bypass", s.bypassPermission());
        assertTrue(s.deepMaskIn("world", World.Environment.NORMAL));
        assertFalse(s.deepMaskIn("world_nether", World.Environment.NETHER));
        assertTrue(s.hidesEntityType("PIG"));
        assertTrue(s.hidesEntityType("player"));
        assertTrue(s.hidesBlockEntity("chest"));
        assertTrue(s.hidesBlockEntity("shulker_box"));
        assertTrue(s.hidesBlockEntity("light_blue_shulker_box"));
        assertTrue(s.hidesBlockEntity("spawner"));
        assertFalse(s.hidesBlockEntity("furnace"));
        assertFalse(s.hidesBlockEntity("chest_minecart"));
    }

    @Test
    void revealLevelTooCloseToTheMaskIsRaised() {
        YamlConfiguration c = bundled();
        c.set("deep-mask.reveal-below-y", 3);
        List<String> warnings = new ArrayList<>();
        AntiEspSettings s = AntiEspSettings.parse(c, warnings::add);
        assertEquals(AntiEspSettings.MIN_GAP, s.revealBelowY());
        assertEquals(1, warnings.size());
    }

    @Test
    void disabledWorldsAndTypesAreCaseInsensitive() {
        YamlConfiguration c = bundled();
        c.set("disabled-worlds", List.of("Event_World"));
        c.set("entities.types", List.of("zombie", "Player"));
        c.set("deep-mask.mask-block", "STONE".toLowerCase());
        AntiEspSettings s = AntiEspSettings.parse(c, w -> { });
        assertFalse(s.deepMaskIn("event_world", World.Environment.NORMAL));
        assertFalse(s.worldAllowed("EVENT_WORLD"));
        assertTrue(s.hidesEntityType("ZOMBIE"));
        assertFalse(s.hidesEntityType("PIG"));
        assertEquals("minecraft:stone", s.maskBlock());
    }

    @Test
    void unknownEnvironmentIsReported() {
        YamlConfiguration c = bundled();
        c.set("enabled-environments", List.of("NORMAL", "MOON"));
        List<String> warnings = new ArrayList<>();
        AntiEspSettings.parse(c, warnings::add);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("MOON"));
    }

    @Test
    void globMatchesPrefixAndSuffix() {
        assertTrue(AntiEspSettings.glob("*shulker_box", "red_shulker_box"));
        assertTrue(AntiEspSettings.glob("chest*", "chest"));
        assertFalse(AntiEspSettings.glob("chest", "trapped_chest"));
        assertTrue(AntiEspSettings.glob("*", "anything"));
    }
}
