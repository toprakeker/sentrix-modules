package dev.toprak.sentrix.grim;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The files shipped in the module jar must parse and contain everything the code reads. */
class BundledResourcesTest {

    private static YamlConfiguration load(String name) throws Exception {
        try (InputStream in = BundledResourcesTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(in, name + " missing from the module resources");
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void defaultConfigParsesWithoutWarningsAndKeepsAutoActionsOff() throws Exception {
        YamlConfiguration cfg = load("config.yml");
        List<String> warnings = new ArrayList<>();
        GrimSettings s = GrimSettings.parse(cfg, warnings::add);
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(2.0, s.weightFor("Reach").getAsDouble());
        assertEquals(0.5, s.weightFor("BadPacketsA").getAsDouble());
        assertEquals(1.0, s.weightFor("Simulation").getAsDouble());
        assertTrue(!s.autoModcheck() && !s.autoDecoy());
        assertEquals("grim.exempt", s.exemptPermission());
    }

    @Test
    void messagesContainEveryKeyTheCodeUses() throws Exception {
        YamlConfiguration messages = load("messages.yml");
        for (String key : Set.of("alert-title", "alert-score", "alert-checks", "button-watch", "button-freeze",
                "button-modcheck", "button-invsee", "button-watch-hover", "button-freeze-hover",
                "button-modcheck-hover", "button-invsee-hover")) {
            assertTrue(messages.isString("grim." + key), "messages.yml lacks grim." + key);
        }
    }

    @Test
    void moduleDescriptorNamesTheEntryClass() throws Exception {
        YamlConfiguration module = load("module.yml");
        assertEquals("grim", module.getString("name"));
        assertEquals("dev.toprak.sentrix.grim.GrimModule", module.getString("main"));
        assertTrue(dev.toprak.sentrix.api.module.SentrixModule.class
                .isAssignableFrom(Class.forName(module.getString("main"))));
    }
}
