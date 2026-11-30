package dev.toprak.sentrix.antivpn.net;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrivateNetworksTest {

    private static boolean priv(String s) {
        return PrivateNetworks.contains(IpAddress.parse(s).orElseThrow());
    }

    @Test
    void lanLoopbackCgnatLinkLocal() {
        for (String s : new String[]{"127.0.0.1", "10.0.0.5", "172.16.0.1", "172.31.255.255", "192.168.1.20",
                "100.64.0.1", "100.127.255.255", "169.254.1.1", "0.0.0.0", "::1", "::", "fd12:3456::1", "fc00::1",
                "fe80::1", "::ffff:192.168.1.8"}) {
            assertTrue(priv(s), s);
        }
    }

    @Test
    void publicAddressesAreNotPrivate() {
        for (String s : new String[]{"8.8.8.8", "1.1.1.1", "172.32.0.1", "172.15.255.255", "100.63.255.255",
                "100.128.0.0", "192.169.0.1", "11.0.0.1", "2001:4860:4860::8888", "fec0::1", "2a00:1450::1"}) {
            assertFalse(priv(s), s);
        }
    }
}
