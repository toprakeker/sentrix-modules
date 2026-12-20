package dev.toprak.sentrix.grim.embedded;

/**
 * Rewrites a class file of the Grim jar right before {@link PayloadClassLoader} defines it.
 *
 * <p>On a server this is Paper's own plugin rewriting ({@link PaperRewriter}): the same step Paper's plugin class
 * loader runs on every class of a {@code plugin.yml} plugin, which the embedded Grim would otherwise skip.</p>
 */
@FunctionalInterface
interface ClassRewriter {

    /** Leaves every class as it is. */
    ClassRewriter NONE = (path, bytes) -> bytes;

    /**
     * @param path  entry name in the jar, e.g. {@code ac/grim/grimac/GrimAPI.class}
     * @param bytes the class file
     * @return the class file to define (may be {@code bytes} itself)
     */
    byte[] rewrite(String path, byte[] bytes);
}
