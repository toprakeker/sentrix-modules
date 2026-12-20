package dev.toprak.sentrix.grim.embedded;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PayloadClassLoaderTest {

    @TempDir
    Path dir;

    private File jar(String... entries) throws IOException {
        File f = dir.resolve("payload.jar").toFile();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(f.toPath()))) {
            for (String e : entries) {
                out.putNextEntry(new JarEntry(e));
                out.write(("content of " + e).getBytes());
                out.closeEntry();
            }
        }
        return f;
    }

    private PayloadClassLoader loader(File jar, Set<String> linked) throws IOException {
        ClassLoader test = getClass().getClassLoader();
        // "plugins" loader that knows nothing, to show the order ends there
        ClassLoader none = new ClassLoader(null) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }
        };
        return new PayloadClassLoader(jar, ClassLoader.getPlatformClassLoader(), test, none, linked, ClassRewriter.NONE);
    }

    @Test
    void sentrixClassesComeFromTheModuleLoader() throws Exception {
        try (PayloadClassLoader l = loader(jar("x.txt"), Set.of())) {
            assertSame(EmbeddedGrim.class, l.loadClass(EmbeddedGrim.class.getName()));
        }
    }

    @Test
    void linkedClassesAreDefinedAgainInsideThePayloadLoader() throws Exception {
        try (PayloadClassLoader l = loader(jar("x.txt"), Set.of(LinkedProbe.class.getName()))) {
            Class<?> c = l.loadClass(LinkedProbe.class.getName());
            assertNotSame(LinkedProbe.class, c);
            assertSame(l, c.getClassLoader());
            assertEquals("sentrix-grim", c.getMethod("loaderName").invoke(null));
        }
    }

    @Test
    void jdkClassesComeFromTheServerSideAndUnknownClassesFail() throws Exception {
        try (PayloadClassLoader l = loader(jar("x.txt"), Set.of())) {
            assertSame(String.class, l.loadClass("java.lang.String"));
            assertThrows(ClassNotFoundException.class, () -> l.loadClass("org.example.Nothing"));
        }
    }

    @Test
    void resourcesComeFromThePayloadJarOnly() throws Exception {
        try (PayloadClassLoader l = loader(jar("config/en.yml"), Set.of())) {
            try (InputStream in = l.getResourceAsStream("config/en.yml")) {
                assertNotNull(in);
                assertEquals("content of config/en.yml", new String(in.readAllBytes()));
            }
            // present on the test class path, but not in the payload: must not leak in
            assertNull(l.getResource("dev/toprak/sentrix/grim/embedded/LinkedProbe.class"));
        }
    }
}
