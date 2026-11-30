package dev.toprak.sentrix.antivpn.net;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Locale;
import java.util.Optional;

/**
 * An IPv4 or IPv6 address as unsigned numbers. IPv4 uses {@code lo} only (0 .. 2^32-1); IPv6 uses {@code hi}
 * (first 64 bits) and {@code lo} (last 64 bits). IPv4-mapped IPv6 addresses ({@code ::ffff:1.2.3.4}) become IPv4.
 * Parsing never touches DNS.
 */
public final class IpAddress {

    private final boolean v4;
    private final long hi;
    private final long lo;

    private IpAddress(boolean v4, long hi, long lo) {
        this.v4 = v4;
        this.hi = hi;
        this.lo = lo;
    }

    /**
     * @param value 32-bit address as unsigned number
     * @return the address
     */
    public static IpAddress v4(long value) {
        return new IpAddress(true, 0, value & 0xFFFFFFFFL);
    }

    /**
     * @param hi first 64 bits
     * @param lo last 64 bits
     * @return the address, IPv4 if it is IPv4-mapped
     */
    public static IpAddress v6(long hi, long lo) {
        if (hi == 0 && (lo >>> 32) == 0xFFFFL) {
            return v4(lo & 0xFFFFFFFFL);
        }
        return new IpAddress(false, hi, lo);
    }

    /**
     * @param address a resolved address
     * @return the address in this form
     */
    public static IpAddress of(InetAddress address) {
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address || b.length == 4) {
            return v4(((b[0] & 0xFFL) << 24) | ((b[1] & 0xFFL) << 16) | ((b[2] & 0xFFL) << 8) | (b[3] & 0xFFL));
        }
        if (address instanceof Inet6Address || b.length == 16) {
            long h = 0;
            long l = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (b[i] & 0xFFL);
                l = (l << 8) | (b[i + 8] & 0xFFL);
            }
            return v6(h, l);
        }
        throw new IllegalArgumentException("unknown address type");
    }

    /**
     * Parses a literal address. Strict: only dotted quads for IPv4, standard IPv6 text (with {@code ::} and an optional
     * trailing dotted quad); no host names, no zone ids, no brackets.
     *
     * @param text the text
     * @return the address, or empty if the text is not an address
     */
    public static Optional<IpAddress> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String s = text.trim();
        if (s.isEmpty()) {
            return Optional.empty();
        }
        if (s.indexOf(':') >= 0) {
            return parseV6(s);
        }
        long v = parseV4(s);
        return v < 0 ? Optional.empty() : Optional.of(v4(v));
    }

    /** @return -1 if invalid */
    private static long parseV4(String s) {
        int parts = 0;
        long value = 0;
        int i = 0;
        int n = s.length();
        while (parts < 4) {
            int start = i;
            int octet = 0;
            while (i < n && Character.isDigit(s.charAt(i))) {
                octet = octet * 10 + (s.charAt(i) - '0');
                i++;
                if (i - start > 3) {
                    return -1;
                }
            }
            if (i == start || octet > 255) {
                return -1;
            }
            value = (value << 8) | octet;
            parts++;
            if (parts < 4) {
                if (i >= n || s.charAt(i) != '.') {
                    return -1;
                }
                i++;
            }
        }
        return i == n ? value : -1;
    }

    private static Optional<IpAddress> parseV6(String s) {
        int[] groups = new int[8];
        int count = 0;
        int doubleColonAt = -1;
        String rest = s;
        // A trailing dotted quad fills the last two groups.
        long tailV4 = -1;
        int lastColon = rest.lastIndexOf(':');
        if (rest.indexOf('.', lastColon) >= 0) {
            tailV4 = parseV4(rest.substring(lastColon + 1));
            if (tailV4 < 0) {
                return Optional.empty();
            }
            rest = rest.substring(0, lastColon + 1);
            if (rest.endsWith("::")) {
                // "::1.2.3.4" or "::ffff:1.2.3.4" -> keep the double colon, drop nothing else
            } else if (rest.endsWith(":")) {
                rest = rest.substring(0, rest.length() - 1);
            }
        }
        int maxGroups = tailV4 >= 0 ? 6 : 8;
        int i = 0;
        int n = rest.length();
        if (rest.startsWith("::")) {
            doubleColonAt = 0;
            i = 2;
        } else if (rest.startsWith(":")) {
            return Optional.empty();
        }
        while (i < n) {
            int start = i;
            int value = 0;
            while (i < n && Character.digit(rest.charAt(i), 16) >= 0) {
                value = (value << 4) | Character.digit(rest.charAt(i), 16);
                i++;
                if (i - start > 4) {
                    return Optional.empty();
                }
            }
            if (i == start) {
                return Optional.empty();
            }
            if (count >= maxGroups) {
                return Optional.empty();
            }
            groups[count++] = value;
            if (i == n) {
                break;
            }
            if (rest.charAt(i) != ':') {
                return Optional.empty();
            }
            i++;
            if (i < n && rest.charAt(i) == ':') {
                if (doubleColonAt >= 0) {
                    return Optional.empty();
                }
                doubleColonAt = count;
                i++;
            } else if (i == n) {
                return Optional.empty(); // trailing single colon
            }
        }
        int[] full = new int[8];
        if (doubleColonAt >= 0) {
            if (count >= maxGroups) {
                return Optional.empty(); // "::" must stand for at least one group
            }
            int tail = count - doubleColonAt;
            System.arraycopy(groups, 0, full, 0, doubleColonAt);
            System.arraycopy(groups, doubleColonAt, full, maxGroups - tail, tail);
        } else {
            if (count != maxGroups) {
                return Optional.empty();
            }
            System.arraycopy(groups, 0, full, 0, count);
        }
        if (tailV4 >= 0) {
            full[6] = (int) (tailV4 >>> 16);
            full[7] = (int) (tailV4 & 0xFFFF);
        }
        long h = 0;
        long l = 0;
        for (int g = 0; g < 4; g++) {
            h = (h << 16) | full[g];
            l = (l << 16) | full[g + 4];
        }
        return Optional.of(v6(h, l));
    }

    /** @return true for IPv4 */
    public boolean isV4() {
        return v4;
    }

    /** @return first 64 bits (IPv6), 0 for IPv4 */
    public long hi() {
        return hi;
    }

    /** @return last 64 bits (IPv6) or the 32-bit value (IPv4) */
    public long lo() {
        return lo;
    }

    /** @return 32 or 128 */
    public int bits() {
        return v4 ? 32 : 128;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof IpAddress a && a.v4 == v4 && a.hi == hi && a.lo == lo;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(hi) * 31 + Long.hashCode(lo) + (v4 ? 7 : 0);
    }

    /** @return dotted quad, or compressed IPv6 text (lower case, longest zero run as {@code ::}) */
    @Override
    public String toString() {
        if (v4) {
            return ((lo >>> 24) & 0xFF) + "." + ((lo >>> 16) & 0xFF) + "." + ((lo >>> 8) & 0xFF) + "." + (lo & 0xFF);
        }
        int[] g = new int[8];
        for (int i = 0; i < 4; i++) {
            g[i] = (int) ((hi >>> (48 - 16 * i)) & 0xFFFF);
            g[i + 4] = (int) ((lo >>> (48 - 16 * i)) & 0xFFFF);
        }
        int bestStart = -1;
        int bestLen = 0;
        for (int i = 0; i < 8; ) {
            if (g[i] != 0) {
                i++;
                continue;
            }
            int j = i;
            while (j < 8 && g[j] == 0) {
                j++;
            }
            if (j - i > bestLen && j - i >= 2) {
                bestStart = i;
                bestLen = j - i;
            }
            i = j;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                sb.append("::");
                i += bestLen - 1;
                continue;
            }
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ':') {
                sb.append(':');
            }
            sb.append(Integer.toHexString(g[i]));
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }
}
