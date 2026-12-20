package dev.toprak.sentrix.grim.embedded;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Classes of the Grim jar must be defined from the rewriter's output (Paper's plugin rewriting on a server). */
class PayloadRewriteTest {

    private static final String PROBE = "probe.RewriteProbe";
    private static final String PROBE_PATH = "probe/RewriteProbe.class";

    @TempDir
    Path dir;

    private File payloadWithProbe() throws Exception {
        byte[] probe;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(PROBE_PATH)) {
            probe = in.readAllBytes();
        }
        File f = dir.resolve("payload.jar").toFile();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(f.toPath()))) {
            out.putNextEntry(new JarEntry(PROBE_PATH));
            out.write(probe);
            out.closeEntry();
        }
        return f;
    }

    private static byte[] swap(byte[] b, String from, String to) {
        byte[] f = from.getBytes(StandardCharsets.UTF_8);
        byte[] t = to.getBytes(StandardCharsets.UTF_8);
        byte[] out = b.clone();
        outer:
        for (int i = 0; i + f.length <= out.length; i++) {
            for (int k = 0; k < f.length; k++) {
                if (out[i + k] != f[k]) {
                    continue outer;
                }
            }
            System.arraycopy(t, 0, out, i, t.length);
            return out;
        }
        throw new AssertionError(from + " not found");
    }

    private static ClassLoader none() {
        return new ClassLoader(null) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }
        };
    }

    @Test
    void payloadClassesAreDefinedFromTheRewrittenBytes() throws Exception {
        List<String> seen = new ArrayList<>();
        ClassRewriter rewriter = (path, bytes) -> {
            seen.add(path);
            return swap(bytes, "BEFORE1", "AFTER_1");
        };
        try (PayloadClassLoader l = new PayloadClassLoader(payloadWithProbe(), ClassLoader.getPlatformClassLoader(),
                getClass().getClassLoader(), none(), Set.of(), rewriter)) {
            Class<?> c = l.loadClass(PROBE);
            assertSame(l, c.getClassLoader());
            assertEquals("AFTER_1", c.getMethod("value").invoke(null));
            assertEquals(List.of(PROBE_PATH), seen);
            assertNotNull(c.getPackage());
            assertEquals("probe", c.getPackageName());
            // loaded once, not rewritten again
            assertSame(c, l.loadClass(PROBE));
            assertEquals(1, seen.size());
        }
    }

    @Test
    void paperRewriterPassesGrimsDescriptorAndPath() throws Exception {
        AtomicReference<PluginDescriptionFile> got = new AtomicReference<>();
        AtomicReference<String> gotPath = new AtomicReference<>();
        PluginDescriptionFile pdf = new PluginDescriptionFile(new StringReader(
                "name: GrimAC\nversion: 1\nmain: a.B\napi-version: \"1.13\"\n"));
        PaperRewriter r = new PaperRewriter(pdf, (d, p, b) -> {
            got.set(d);
            gotPath.set(p);
            return new byte[]{1, 2};
        }, Logger.getAnonymousLogger());
        assertArrayEquals(new byte[]{1, 2}, r.rewrite("x/Y.class", new byte[]{9}));
        assertSame(pdf, got.get());
        assertEquals("x/Y.class", gotPath.get());
        assertEquals("1.13", r.apiVersion());
    }

    @Test
    void aFailingHookLeavesTheClassUnchangedAndWarnsOnce() {
        PluginDescriptionFile pdf = new PluginDescriptionFile("GrimAC", "1", "a.B");
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        List<LogRecord> records = new ArrayList<>();
        log.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { records.add(r); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        PaperRewriter r = new PaperRewriter(pdf, (d, p, b) -> {
            throw new NoSuchMethodError("processClass");
        }, log);
        byte[] in = {7, 7};
        assertSame(in, r.rewrite("a/A.class", in));
        assertSame(in, r.rewrite("a/B.class", in));
        assertEquals(1, records.size());
        assertTrue(records.get(0).getMessage().contains("a/A.class"));
        PaperRewriter nullOut = new PaperRewriter(pdf, (d, p, b) -> null, log);
        assertSame(in, nullOut.rewrite("a/C.class", in));
    }
}
