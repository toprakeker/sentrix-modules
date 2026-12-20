package dev.toprak.sentrix.grim.embedded;

import dev.toprak.sentrix.api.module.ModuleContext;
import dev.toprak.sentrix.grim.FlagSink;
import dev.toprak.sentrix.grim.embedded.host.GrimHost;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The embedded GrimAC: the converted Grim jar nested in this module jar, unpacked to
 * {@code plugins/Sentrix/modules/grim/lib/}, loaded by a {@link PayloadClassLoader} and run through {@link GrimHost}.
 * Grim keeps its own data in {@code plugins/Sentrix/modules/grim/grimac/}.
 */
public final class EmbeddedGrim {

    /** Converted Grim jar inside the module jar. */
    public static final String PAYLOAD = "grim/grimac-payload.jar";
    /** The converter's report inside the module jar (copied from the payload). */
    public static final String INFO = "grim/convert.properties";
    /** Bridge class defined next to the embedded Grim API. */
    static final String BRIDGE = "dev.toprak.sentrix.grim.GrimBridge";

    private final ModuleContext ctx;
    private final Properties info;
    private final PayloadClassLoader loader;
    private final GrimHost host;

    private EmbeddedGrim(ModuleContext ctx, Properties info, PayloadClassLoader loader, GrimHost host) {
        this.ctx = ctx;
        this.info = info;
        this.loader = loader;
        this.host = host;
    }

    /**
     * @param ctx module context
     * @return the converter report of the nested Grim, or {@code null} if this jar was built without one
     * @throws IOException if the report cannot be read
     */
    public static Properties info(ModuleContext ctx) throws IOException {
        try (InputStream in = ctx.resource(INFO)) {
            if (in == null) {
                return null;
            }
            Properties p = new Properties();
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return p;
        }
    }

    /**
     * Unpacks, loads and enables the embedded Grim (its {@code onLoad} and {@code onEnable}).
     *
     * @param ctx  module context
     * @param info converter report
     * @return the running Grim
     * @throws Exception if Grim cannot start; everything it registered is removed again
     */
    public static EmbeddedGrim start(ModuleContext ctx, Properties info) throws Exception {
        String version = info.getProperty("grim.version", "unknown");
        String entryName = info.getProperty("grim.entry");
        if (entryName == null) {
            throw new IllegalStateException(INFO + " has no grim.entry");
        }
        File grimData = new File(ctx.dataFolder(), "grimac");
        migrateOldDataFolder(ctx, grimData);
        mirrorBStatsConfig(ctx);
        File payload = unpack(ctx, version);

        String pluginYml = pluginYml(payload);
        // Paper's plugin bytecode rewriting for Grim's api-version, as Paper does for the GrimAC plugin
        PaperRewriter rewriter = PaperRewriter.forServer(pluginYml, ctx.logger());
        ctx.logger().info("Grim classes go through Paper's plugin bytecode rewriting (api-version "
                + rewriter.apiVersion() + "), like the GrimAC plugin.");
        ClassLoader module = EmbeddedGrim.class.getClassLoader();
        PayloadClassLoader loader = new PayloadClassLoader(payload, Bukkit.class.getClassLoader(), module,
                ctx.plugin().getClass().getClassLoader(), Set.of(BRIDGE), rewriter);
        GrimHost host = null;
        try {
            Class<?> entry = Class.forName(entryName, true, loader);
            host = GrimHost.sentrixCreate(new GrimHost.Settings(ctx.plugin(), grimData, payload, loader, ctx.logger(),
                    pluginYml), entry);
            host.onLoad();
            host.sentrixEnable();
            return new EmbeddedGrim(ctx, info, loader, host);
        } catch (Throwable t) {
            if (host != null) {
                try {
                    host.sentrixDisable();
                } catch (Throwable ignored) {
                    // already failing
                }
                host.sentrixCleanup();
            }
            loader.close();
            throw t instanceof Exception e ? e : new IllegalStateException(t);
        }
    }

    /** Grim's original {@code plugin.yml} (moved to {@code META-INF/sentrix-grim/} by the converter). */
    static String pluginYml(File payload) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(payload)) {
            java.util.zip.ZipEntry e = zip.getEntry("META-INF/sentrix-grim/plugin.yml");
            if (e == null) {
                throw new IllegalStateException("the payload has no META-INF/sentrix-grim/plugin.yml");
            }
            try (InputStream in = zip.getInputStream(e)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    /**
     * Copies {@code plugins/GrimAC/} (config, punishments, history database) to the embedded data folder on the first
     * start, so a server switching from the GrimAC plugin keeps its Grim setup. The old folder is left in place.
     */
    static void migrateOldDataFolder(ModuleContext ctx, File grimData) throws IOException {
        File old = new File(ctx.plugin().getDataFolder().getParentFile(), "GrimAC");
        if (grimData.exists() || !old.isDirectory()) {
            return;
        }
        Path from = old.toPath();
        Path to = grimData.toPath();
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, to.resolve(from.relativize(file).toString()), StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
        ctx.logger().info("Copied " + old.getPath() + " to " + grimData.getPath()
                + " (first start of the embedded Grim; the old folder was left as it is).");
    }

    /**
     * bStats (used by Grim and its PacketEvents) reads its settings from {@code <dataFolder>/../bStats/config.yml},
     * which for the embedded Grim is {@code plugins/Sentrix/modules/grim/bStats/}. Copy the server-wide
     * {@code plugins/bStats/config.yml} there on every start, so a global opt-out also covers the embedded Grim.
     */
    static void mirrorBStatsConfig(ModuleContext ctx) {
        File global = new File(ctx.plugin().getDataFolder().getParentFile(), "bStats/config.yml");
        if (!global.isFile()) {
            return;
        }
        File local = new File(ctx.dataFolder(), "bStats/config.yml");
        try {
            local.getParentFile().mkdirs();
            Files.copy(global.toPath(), local.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            ctx.logger().warning("Could not copy " + global + " to " + local + ": " + e.getMessage());
        }
    }

    /** Writes the nested jar to {@code lib/grimac-<version>.jar} unless an identical file is there already. */
    static File unpack(ModuleContext ctx, String version) throws IOException {
        byte[] bytes;
        try (InputStream in = ctx.resource(PAYLOAD)) {
            if (in == null) {
                throw new IllegalStateException("this module jar has no " + PAYLOAD);
            }
            bytes = in.readAllBytes();
        }
        File lib = new File(ctx.dataFolder(), "lib");
        lib.mkdirs();
        String safe = version.replaceAll("[^A-Za-z0-9._+-]", "_");
        File target = new File(lib, "grimac-" + safe + ".jar");
        if (!target.isFile() || !sha256(Files.readAllBytes(target.toPath())).equals(sha256(bytes))) {
            Path tmp = Files.createTempFile(lib.toPath(), "grimac-", ".tmp");
            Files.write(tmp, bytes);
            Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        File[] old = lib.listFiles((d, n) -> n.startsWith("grimac-") && !n.equals(target.getName()));
        if (old != null) {
            for (File f : old) {
                f.delete();
            }
        }
        return target;
    }

    private static String sha256(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Subscribes the Sentrix bridge to the embedded Grim's flag channel.
     *
     * @param owner            the Sentrix plugin
     * @param sink             receives the flags
     * @param exemptPermission skipped permission
     * @param log              module logger
     * @return the subscription
     * @throws ReflectiveOperationException if the bridge class cannot be linked against the embedded Grim API
     */
    public AutoCloseable bridge(Plugin owner, FlagSink sink, String exemptPermission, Logger log)
            throws ReflectiveOperationException {
        Class<?> c = Class.forName(BRIDGE, true, loader);
        return (AutoCloseable) c.getConstructor(Plugin.class, FlagSink.class, String.class, Logger.class)
                .newInstance(owner, sink, exemptPermission, log);
    }

    /** @return Grim's version string, e.g. {@code 2.3.75-e457d55} */
    public String version() {
        return info.getProperty("grim.version", "unknown");
    }

    /** @return Grim's data folder */
    public File dataFolder() {
        return host.getDataFolder();
    }

    /** Disables Grim ({@code onDisable}), removes what it registered and closes the class loader. */
    public void stop() {
        try {
            host.sentrixDisable();
        } catch (Throwable t) {
            ctx.logger().log(java.util.logging.Level.WARNING, "Embedded Grim threw while stopping", t);
        } finally {
            host.sentrixCleanup();
            try {
                loader.close();
            } catch (IOException ignored) {
                // the jar stays on disk anyway
            }
        }
    }
}
