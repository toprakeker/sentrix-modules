package probe;

/** Test class that {@code PayloadRewriteTest} puts into a payload jar; the rewriter swaps its constant. */
public final class RewriteProbe {
    public static String value() {
        return "BEFORE1";
    }
}
