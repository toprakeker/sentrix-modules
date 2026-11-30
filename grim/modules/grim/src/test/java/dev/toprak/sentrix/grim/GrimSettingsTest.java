package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.alert.AlertSeverity;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrimSettingsTest {

    private static GrimSettings parse(String yaml, List<String> warnings) throws Exception {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.loadFromString(yaml);
        return GrimSettings.parse(cfg, warnings::add);
    }

    @Test
    void defaultsApplyWhenNothingIsConfigured() throws Exception {
        GrimSettings s = parse("", new ArrayList<>());
        assertEquals(1.0, s.weightFor("Simulation").getAsDouble());
        assertEquals(5000, s.cooldownMillis());
        assertEquals("grim.exempt", s.exemptPermission());
        assertEquals(AlertSeverity.CRITICAL, s.severity());
        assertFalse(s.autoModcheck());
        assertFalse(s.autoDecoy());
    }

    @Test
    void overridesAreCaseInsensitiveAndPrefixWildcardsPickTheLongestMatch() throws Exception {
        GrimSettings s = parse("""
                suspicion:
                  default-weight: 1.5
                  weights:
                    Reach: 3.0
                    "BadPackets*": 0.5
                    "BadPacketsA*": 0.1
                """, new ArrayList<>());
        assertEquals(3.0, s.weightFor("reach").getAsDouble());
        assertEquals(3.0, s.weightFor("REACH").getAsDouble());
        assertEquals(0.5, s.weightFor("BadPacketsF").getAsDouble());
        assertEquals(0.1, s.weightFor("BadPacketsAB").getAsDouble());
        assertEquals(1.5, s.weightFor("Timer").getAsDouble());
    }

    @Test
    void ignoreListAndZeroWeightsDropChecks() throws Exception {
        GrimSettings s = parse("""
                suspicion:
                  weights:
                    Velocity: 0
                  ignore: [Exploit, "Post*"]
                """, new ArrayList<>());
        assertTrue(s.weightFor("Exploit").isEmpty());
        assertTrue(s.weightFor("exploit").isEmpty());
        assertTrue(s.weightFor("PostA").isEmpty());
        assertTrue(s.weightFor("Velocity").isEmpty());
        assertTrue(s.weightFor("Reach").isPresent());
    }

    @Test
    void ignoreBeatsAnExplicitWeight() throws Exception {
        GrimSettings s = parse("""
                suspicion:
                  weights: {Reach: 5}
                  ignore: [Reach]
                """, new ArrayList<>());
        assertTrue(s.weightFor("Reach").isEmpty());
    }

    @Test
    void invalidValuesFallBackWithAWarning() throws Exception {
        List<String> warnings = new ArrayList<>();
        GrimSettings s = parse("""
                suspicion:
                  default-weight: -2
                  cooldown-seconds: -1
                  weights: {Reach: abc}
                alert:
                  severity: loud
                """, warnings);
        assertEquals(1.0, s.weightFor("X").getAsDouble());
        assertEquals(5000, s.cooldownMillis());
        assertEquals(AlertSeverity.CRITICAL, s.severity());
        assertEquals(4, warnings.size(), warnings.toString());
    }

    @Test
    void autoActionsAndSeverityAreRead() throws Exception {
        GrimSettings s = parse("""
                alert: {severity: warning}
                auto: {modcheck: true, decoy: true}
                exempt-permission: ""
                """, new ArrayList<>());
        assertEquals(AlertSeverity.WARNING, s.severity());
        assertTrue(s.autoModcheck());
        assertTrue(s.autoDecoy());
        assertEquals("", s.exemptPermission());
    }
}
