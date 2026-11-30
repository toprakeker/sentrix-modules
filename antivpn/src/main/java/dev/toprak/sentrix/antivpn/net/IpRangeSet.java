package dev.toprak.sentrix.antivpn.net;

import java.util.Arrays;
import java.util.Optional;

/**
 * An immutable set of IPv4 and IPv6 ranges. Ranges are sorted and merged when built, so a lookup is one binary
 * search (O(log n)) and memory is a few longs per merged range, whatever the number of input lines.
 */
public final class IpRangeSet {

    /** The empty set. */
    public static final IpRangeSet EMPTY = new Builder().build();

    private final long[] v4Start;
    private final long[] v4End;
    private final long[] v6StartHi;
    private final long[] v6StartLo;
    private final long[] v6EndHi;
    private final long[] v6EndLo;

    private IpRangeSet(long[] v4Start, long[] v4End, long[] v6StartHi, long[] v6StartLo, long[] v6EndHi, long[] v6EndLo) {
        this.v4Start = v4Start;
        this.v4End = v4End;
        this.v6StartHi = v6StartHi;
        this.v6StartLo = v6StartLo;
        this.v6EndHi = v6EndHi;
        this.v6EndLo = v6EndLo;
    }

    /** @return a new builder */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * @param address the address
     * @return true if one of the ranges contains it
     */
    public boolean contains(IpAddress address) {
        if (address.isV4()) {
            long x = address.lo();
            int lo = 0;
            int hi = v4Start.length - 1;
            int found = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (v4Start[mid] <= x) {
                    found = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return found >= 0 && x <= v4End[found];
        }
        long xh = address.hi();
        long xl = address.lo();
        int lo = 0;
        int hi = v6StartHi.length - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (compare(v6StartHi[mid], v6StartLo[mid], xh, xl) <= 0) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found >= 0 && compare(xh, xl, v6EndHi[found], v6EndLo[found]) <= 0;
    }

    /** @return number of merged IPv4 ranges */
    public int v4Ranges() {
        return v4Start.length;
    }

    /** @return number of merged IPv6 ranges */
    public int v6Ranges() {
        return v6StartHi.length;
    }

    /** @return true if nothing is in the set */
    public boolean isEmpty() {
        return v4Start.length == 0 && v6StartHi.length == 0;
    }

    static int compare(long ah, long al, long bh, long bl) {
        int c = Long.compareUnsigned(ah, bh);
        return c != 0 ? c : Long.compareUnsigned(al, bl);
    }

    /**
     * Parses {@code a.b.c.d}, {@code a.b.c.d/n}, an IPv6 address or {@code ipv6/n}. Host bits below the prefix are
     * ignored ({@code 10.1.2.3/8} means {@code 10.0.0.0/8}).
     *
     * @param text the text
     * @return {@code [first, last]} of the range, or empty if the text is no address/CIDR
     */
    public static Optional<IpAddress[]> parseCidr(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String s = text.trim();
        int slash = s.indexOf('/');
        String addr = slash < 0 ? s : s.substring(0, slash);
        Optional<IpAddress> base = IpAddress.parse(addr);
        if (base.isEmpty()) {
            return Optional.empty();
        }
        IpAddress a = base.get();
        // An IPv4-mapped IPv6 CIDR (::ffff:1.2.3.0/120) became IPv4: shift its prefix down by 96.
        boolean mapped = a.isV4() && addr.indexOf(':') >= 0;
        int max = a.isV4() ? 32 : 128;
        int prefix = max;
        if (slash >= 0) {
            String p = s.substring(slash + 1);
            if (p.isEmpty() || p.length() > 3 || !p.chars().allMatch(Character::isDigit)) {
                return Optional.empty();
            }
            prefix = Integer.parseInt(p);
            if (mapped) {
                if (prefix < 96 || prefix > 128) {
                    return Optional.empty();
                }
                prefix -= 96;
            }
            if (prefix > max) {
                return Optional.empty();
            }
        }
        if (a.isV4()) {
            long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            long start = a.lo() & mask;
            long end = start | (~mask & 0xFFFFFFFFL);
            return Optional.of(new IpAddress[]{IpAddress.v4(start), IpAddress.v4(end)});
        }
        long hiMask;
        long loMask;
        if (prefix == 0) {
            hiMask = 0;
            loMask = 0;
        } else if (prefix <= 64) {
            hiMask = -1L << (64 - prefix);
            loMask = 0;
        } else {
            hiMask = -1L;
            loMask = -1L << (128 - prefix);
        }
        long sh = a.hi() & hiMask;
        long sl = a.lo() & loMask;
        // A bound inside ::ffff:0:0/96 turns into IPv4; Builder#add keeps only the IPv6 part of such a mixed range.
        return Optional.of(new IpAddress[]{IpAddress.v6(sh, sl), IpAddress.v6(sh | ~hiMask, sl | ~loMask)});
    }

    /** Collects ranges; not thread-safe. */
    public static final class Builder {
        private long[] v4 = new long[64];
        private int v4n;
        private long[] v6 = new long[64];
        private int v6n;

        /**
         * Adds a range. Both ends must be of the same family.
         *
         * @param first first address
         * @param last  last address (inclusive)
         * @return this
         */
        public Builder add(IpAddress first, IpAddress last) {
            if (first.isV4() != last.isV4()) {
                // a range across the IPv4-mapped block: keep the IPv6 part only
                if (!first.isV4()) {
                    addV6(first.hi(), first.lo(), 0, 0x0000FFFEFFFFFFFFL);
                }
                return this;
            }
            if (first.isV4()) {
                long a = first.lo();
                long b = last.lo();
                if (a > b) {
                    return this;
                }
                if (v4n + 2 > v4.length) {
                    v4 = Arrays.copyOf(v4, v4.length * 2);
                }
                v4[v4n++] = a;
                v4[v4n++] = b;
            } else {
                addV6(first.hi(), first.lo(), last.hi(), last.lo());
            }
            return this;
        }

        private void addV6(long sh, long sl, long eh, long el) {
            if (compare(sh, sl, eh, el) > 0) {
                return;
            }
            if (v6n + 4 > v6.length) {
                v6 = Arrays.copyOf(v6, v6.length * 2);
            }
            v6[v6n++] = sh;
            v6[v6n++] = sl;
            v6[v6n++] = eh;
            v6[v6n++] = el;
        }

        /**
         * Adds one entry in text form (address or CIDR).
         *
         * @param text the entry
         * @return false if the text is not an address or CIDR (nothing added)
         */
        public boolean add(String text) {
            Optional<IpAddress[]> r = parseCidr(text);
            if (r.isEmpty()) {
                return false;
            }
            add(r.get()[0], r.get()[1]);
            return true;
        }

        /**
         * Adds every range of another set.
         *
         * @param other the set
         * @return this
         */
        public Builder addAll(IpRangeSet other) {
            for (int i = 0; i < other.v4Start.length; i++) {
                add(IpAddress.v4(other.v4Start[i]), IpAddress.v4(other.v4End[i]));
            }
            for (int i = 0; i < other.v6StartHi.length; i++) {
                addV6(other.v6StartHi[i], other.v6StartLo[i], other.v6EndHi[i], other.v6EndLo[i]);
            }
            return this;
        }

        /** @return the sorted, merged set */
        public IpRangeSet build() {
            // IPv4: sort pairs by start, then merge overlapping or touching ranges.
            int n4 = v4n / 2;
            long[][] pairs = new long[n4][];
            for (int i = 0; i < n4; i++) {
                pairs[i] = new long[]{v4[2 * i], v4[2 * i + 1]};
            }
            Arrays.sort(pairs, (x, y) -> Long.compare(x[0], y[0]));
            long[] s4 = new long[n4];
            long[] e4 = new long[n4];
            int m4 = 0;
            for (long[] p : pairs) {
                if (m4 > 0 && p[0] <= e4[m4 - 1] + 1) {
                    e4[m4 - 1] = Math.max(e4[m4 - 1], p[1]);
                } else {
                    s4[m4] = p[0];
                    e4[m4] = p[1];
                    m4++;
                }
            }
            int n6 = v6n / 4;
            long[][] quads = new long[n6][];
            for (int i = 0; i < n6; i++) {
                quads[i] = new long[]{v6[4 * i], v6[4 * i + 1], v6[4 * i + 2], v6[4 * i + 3]};
            }
            Arrays.sort(quads, (x, y) -> compare(x[0], x[1], y[0], y[1]));
            long[] sh = new long[n6];
            long[] sl = new long[n6];
            long[] eh = new long[n6];
            long[] el = new long[n6];
            int m6 = 0;
            for (long[] q : quads) {
                if (m6 > 0 && touches(eh[m6 - 1], el[m6 - 1], q[0], q[1])) {
                    if (compare(q[2], q[3], eh[m6 - 1], el[m6 - 1]) > 0) {
                        eh[m6 - 1] = q[2];
                        el[m6 - 1] = q[3];
                    }
                } else {
                    sh[m6] = q[0];
                    sl[m6] = q[1];
                    eh[m6] = q[2];
                    el[m6] = q[3];
                    m6++;
                }
            }
            return new IpRangeSet(Arrays.copyOf(s4, m4), Arrays.copyOf(e4, m4),
                    Arrays.copyOf(sh, m6), Arrays.copyOf(sl, m6), Arrays.copyOf(eh, m6), Arrays.copyOf(el, m6));
        }

        /** @return true if a range ending at (eh,el) overlaps or touches one starting at (sh,sl) (sorted input) */
        private static boolean touches(long eh, long el, long sh, long sl) {
            if (eh == -1L && el == -1L) {
                return true; // previous range runs to the very end
            }
            long nl = el + 1;
            long nh = nl == 0 ? eh + 1 : eh;
            return compare(sh, sl, nh, nl) <= 0;
        }
    }
}
