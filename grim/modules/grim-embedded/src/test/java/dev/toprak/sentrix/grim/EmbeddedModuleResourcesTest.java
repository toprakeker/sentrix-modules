package dev.toprak.sentrix.grim;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddedModuleResourcesTest {

    @Test
    void moduleYmlNamesTheEmbeddedMainClassAndKeepsTheModuleNameGrim() throws Exception {
        // the bridge module's module.yml is on the test class path too; find ours
        String ours = null;
        for (java.net.URL url : java.util.Collections.list(
                GrimEmbeddedModule.class.getClassLoader().getResources("module.yml"))) {
            try (InputStream in = url.openStream()) {
                String yml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                if (yml.contains("main: dev.toprak.sentrix.grim.GrimEmbeddedModule")) {
                    ours = yml;
                }
            }
        }
        assertNotNull(ours);
        // same module name as the bridge: one data folder, one config, and the loader refuses running both jars
        assertTrue(ours.contains("name: grim\n"), ours);
        assertTrue(ours.contains("api-version: 1"), ours);
    }

    @Test
    void bridgeClassIsPublicSoAnotherLoaderCanDefineIt() throws Exception {
        assertTrue(java.lang.reflect.Modifier.isPublic(GrimBridge.class.getModifiers()));
        assertTrue(java.lang.reflect.Modifier.isPublic(FlagSink.class.getModifiers()));
        assertNotNull(GrimBridge.class.getConstructor(org.bukkit.plugin.Plugin.class, FlagSink.class, String.class,
                java.util.logging.Logger.class));
    }
}
