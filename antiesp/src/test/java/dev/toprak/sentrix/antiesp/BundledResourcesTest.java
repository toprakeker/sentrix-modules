package dev.toprak.sentrix.antiesp;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    void everyMessageKeyUsedInCodeExists() throws Exception {
        YamlConfiguration messages = load("messages.yml");
        String code = Files.readString(Path.of("src/main/java/dev/toprak/sentrix/antiesp/AntiEspModule.java"));
        Matcher m = Pattern.compile("\"(antiesp\\.[a-z.-]+)\"").matcher(code);
        int found = 0;
        while (m.find()) {
            String key = m.group(1);
            if (key.endsWith(".")) {
                continue;
            }
            found++;
            assertTrue(messages.isString(key), "messages.yml lacks " + key);
        }
        assertTrue(found >= 10, "found only " + found + " keys");
        for (String state : new String[]{"surface", "underground", "bypass", "no-mask-world"}) {
            assertTrue(messages.isString("antiesp.state." + state), state);
        }
        for (String reason : new String[]{"packetevents-missing", "packetevents-disabled", "packetevents-unusable", "starting"}) {
            assertTrue(messages.isString("antiesp.reason." + reason), reason);
        }
    }

    @Test
    void moduleDescriptorNamesTheEntryClass() throws Exception {
        YamlConfiguration module = load("module.yml");
        assertEquals("antiesp", module.getString("name"));
        assertEquals("dev.toprak.sentrix.antiesp.AntiEspModule", module.getString("main"));
        assertTrue(dev.toprak.sentrix.api.module.SentrixModule.class
                .isAssignableFrom(Class.forName(module.getString("main"))));
    }
}
