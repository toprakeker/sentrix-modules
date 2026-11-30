package dev.toprak.sentrix.grim.embedded;

/** Test class that {@link PayloadClassLoaderTest} defines a second time inside the payload loader. */
public final class LinkedProbe {
    public static String loaderName() {
        ClassLoader l = LinkedProbe.class.getClassLoader();
        return l == null ? "boot" : String.valueOf(l.getName());
    }
}
