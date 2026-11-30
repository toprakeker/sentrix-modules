package dev.toprak.sentrix.grim.embedded;

import dev.toprak.sentrix.api.module.ModuleContext;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddedGrimFilesTest {

    @TempDir
    Path plugins;

    private ModuleContext context(byte[] payload) {
        File sentrixData = plugins.resolve("Sentrix").toFile();
        File moduleData = plugins.resolve("Sentrix/modules/grim").toFile();
        Plugin plugin = (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
                (p, m, a) -> m.getName().equals("getDataFolder") ? sentrixData : null);
        return (ModuleContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ModuleContext.class},
                (p, m, a) -> switch (m.getName()) {
                    case "plugin" -> plugin;
                    case "dataFolder" -> {
                        moduleData.mkdirs();
                        yield moduleData;
                    }
                    case "logger" -> Logger.getLogger("test");
                    case "resource" -> EmbeddedGrim.PAYLOAD.equals(a[0]) && payload != null
                            ? new ByteArrayInputStream(payload) : null;
                    default -> null;
                });
    }

    @Test
    void oldGrimFolderIsCopiedOnceAndLeftInPlace() throws Exception {
        Path old = plugins.resolve("GrimAC");
        Files.createDirectories(old.resolve("data"));
        Files.writeString(old.resolve("config.yml"), "alerts: true\n");
        Files.writeString(old.resolve("data/history.db"), "db");
        ModuleContext ctx = context(null);
        File target = new File(ctx.dataFolder(), "grimac");

        EmbeddedGrim.migrateOldDataFolder(ctx, target);
        assertEquals("alerts: true\n", Files.readString(target.toPath().resolve("config.yml")));
        assertEquals("db", Files.readString(target.toPath().resolve("data/history.db")));
        assertTrue(Files.exists(old.resolve("config.yml")), "the old folder stays");

        // later edits in the embedded folder are never overwritten by the old one
        Files.writeString(target.toPath().resolve("config.yml"), "alerts: false\n");
        EmbeddedGrim.migrateOldDataFolder(ctx, target);
        assertEquals("alerts: false\n", Files.readString(target.toPath().resolve("config.yml")));
    }

    @Test
    void globalBStatsSettingsAreMirroredOnEveryStart() throws Exception {
        ModuleContext ctx = context(null);
        EmbeddedGrim.mirrorBStatsConfig(ctx); // no global file: nothing happens
        Path local = ctx.dataFolder().toPath().resolve("bStats/config.yml");
        assertFalse(Files.exists(local));

        Path global = plugins.resolve("bStats/config.yml");
        Files.createDirectories(global.getParent());
        Files.writeString(global, "enabled: false\n");
        EmbeddedGrim.mirrorBStatsConfig(ctx);
        assertEquals("enabled: false\n", Files.readString(local));
        Files.writeString(global, "enabled: true\n");
        EmbeddedGrim.mirrorBStatsConfig(ctx);
        assertEquals("enabled: true\n", Files.readString(local));
    }

    @Test
    void payloadIsUnpackedOnceAndOldVersionsAreRemoved() throws Exception {
        byte[] jar = {1, 2, 3};
        ModuleContext ctx = context(jar);
        Path lib = ctx.dataFolder().toPath().resolve("lib");
        Files.createDirectories(lib);
        Files.write(lib.resolve("grimac-2.3.74.jar"), new byte[]{9});

        File f = EmbeddedGrim.unpack(ctx, "2.3.75-e457d55");
        assertEquals("grimac-2.3.75-e457d55.jar", f.getName());
        assertArrayEquals(jar, Files.readAllBytes(f.toPath()));
        assertFalse(Files.exists(lib.resolve("grimac-2.3.74.jar")));
        long modified = f.lastModified();
        Thread.sleep(20);
        EmbeddedGrim.unpack(ctx, "2.3.75-e457d55");
        assertEquals(modified, f.lastModified(), "identical payload is not rewritten");
    }
}
