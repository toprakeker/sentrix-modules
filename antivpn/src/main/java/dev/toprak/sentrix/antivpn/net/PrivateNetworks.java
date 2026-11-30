package dev.toprak.sentrix.antivpn.net;

import java.util.List;

/**
 * Addresses that are never checked or blocked: loopback, private LAN ranges, carrier-grade NAT (100.64.0.0/10, used by
 * Tailscale and many mobile networks), link-local and unspecified addresses, IPv6 unique-local and link-local.
 */
public final class PrivateNetworks {

    /** The ranges, in text form (also shown in the README). */
    public static final List<String> RANGES = List.of(
            "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12",
            "192.168.0.0/16", "255.255.255.255/32",
            "::/128", "::1/128", "fc00::/7", "fe80::/10");

    private static final IpRangeSet SET;

    static {
        IpRangeSet.Builder b = IpRangeSet.builder();
        for (String r : RANGES) {
            if (!b.add(r)) {
                throw new IllegalStateException("bad built-in range " + r);
            }
        }
        SET = b.build();
    }

    private PrivateNetworks() {
    }

    /**
     * @param address the address
     * @return true if it is a LAN, loopback, CGNAT, link-local or unspecified address
     */
    public static boolean contains(IpAddress address) {
        return SET.contains(address);
    }
}
