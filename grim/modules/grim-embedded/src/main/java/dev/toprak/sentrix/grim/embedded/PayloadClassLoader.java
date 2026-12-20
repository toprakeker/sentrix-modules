package dev.toprak.sentrix.grim.embedded;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.util.Enumeration;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Class loader of the converted Grim jar. It resolves classes the way Paper's plugin class loader does for a plugin:
 * the server (Bukkit/Paper, its libraries, the JDK) first, then the Grim jar itself, then other plugins (through the
 * Sentrix plugin's loader, which is how Grim reaches LuckPerms, PlaceholderAPI, ViaVersion...). Resources come from the
 * Grim jar only, like {@code PluginClassLoader#getResource}.
 *
 * <p>Two exceptions: Sentrix module classes ({@code dev.toprak.sentrix.*}, e.g. the {@code GrimHost} superclass) come
 * from the module loader so both sides share one class; and the names in {@code linked} are defined by this loader from
 * the module jar's bytes, so they link against the embedded Grim API (used for {@code GrimBridge}).</p>
 *
 * <p>Like Paper's plugin class loader, every class of the Grim jar goes through a {@link ClassRewriter} before it is
 * defined: on a server that is Paper's plugin bytecode rewriting ({@link PaperRewriter}), without which Grim's
 * calls on API types that changed shape since Grim's build target (e.g. {@code InventoryView}, a class before 1.21
 * and an interface after) fail with {@code IncompatibleClassChangeError}.</p>
 */
final class PayloadClassLoader extends URLClassLoader {

    static {
        registerAsParallelCapable();
    }

    private static final String SENTRIX = "dev.toprak.sentrix.";

    private final ClassLoader server;
    private final ClassLoader module;
    private final ClassLoader plugins;
    private final Set<String> linked;
    private final ClassRewriter rewriter;
    private final JarFile jar;
    private final URL jarUrl;
    private final Manifest manifest;
    private final CodeSource codeSource;

    /**
     * @param payload the converted Grim jar
     * @param server  the server's class loader (parent of the plugin class loaders)
     * @param module  this module's class loader
     * @param plugins the Sentrix plugin's class loader (sees other plugins)
     * @param linked  classes defined here from the module jar
     * @param rewriter applied to every class of the Grim jar before it is defined
     * @throws IOException if the jar cannot be opened
     */
    PayloadClassLoader(File payload, ClassLoader server, ClassLoader module, ClassLoader plugins, Set<String> linked,
                       ClassRewriter rewriter) throws IOException {
        super("sentrix-grim", new URL[]{payload.toURI().toURL()}, server);
        this.server = server;
        this.module = module;
        this.plugins = plugins;
        this.linked = linked;
        this.rewriter = rewriter;
        this.jar = new JarFile(payload);
        this.jarUrl = payload.toURI().toURL();
        this.manifest = jar.getManifest();
        this.codeSource = new CodeSource(jarUrl, (CodeSigner[]) null);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                c = lookup(name);
            }
            if (resolve) {
                resolveClass(c);
            }
            return c;
        }
    }

    private Class<?> lookup(String name) throws ClassNotFoundException {
        if (linked.contains(name)) {
            return defineFromModule(name);
        }
        if (name.startsWith(SENTRIX)) {
            return module.loadClass(name);
        }
        try {
            return server.loadClass(name);
        } catch (ClassNotFoundException ignored) {
            // not a server class
        }
        try {
            return findClass(name);
        } catch (ClassNotFoundException ignored) {
            // not in the Grim jar
        }
        return plugins.loadClass(name);
    }

    private Class<?> defineFromModule(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class";
        try (InputStream in = module.getResourceAsStream(path)) {
            if (in == null) {
                throw new ClassNotFoundException(name + " (not in the module jar)");
            }
            byte[] b = in.readAllBytes();
            return defineClass(name, b, 0, b.length);
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
        }
    }

    /** Reads a class from the Grim jar, rewrites it and defines it (as {@code PluginClassLoader#findClass} does). */
    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class";
        JarEntry entry = jar.getJarEntry(path);
        if (entry == null) {
            throw new ClassNotFoundException(name);
        }
        byte[] b;
        try (InputStream in = jar.getInputStream(entry)) {
            b = in.readAllBytes();
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
        }
        b = rewriter.rewrite(path, b);
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            String pkg = name.substring(0, dot);
            if (getDefinedPackage(pkg) == null) {
                try {
                    if (manifest != null) {
                        definePackage(pkg, manifest, jarUrl);
                    } else {
                        definePackage(pkg, null, null, null, null, null, null, null);
                    }
                } catch (IllegalArgumentException ignored) {
                    // defined by a parallel load in the meantime
                }
            }
        }
        return defineClass(name, b, 0, b.length, codeSource);
    }

    @Override
    public void close() throws IOException {
        try {
            super.close();
        } finally {
            jar.close();
        }
    }

    @Override
    public URL getResource(String name) {
        return findResource(name);
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        return findResources(name);
    }
}
