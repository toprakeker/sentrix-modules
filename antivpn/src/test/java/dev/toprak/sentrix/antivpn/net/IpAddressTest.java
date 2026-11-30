package dev.toprak.sentrix.antivpn.net;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpAddressTest {

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow(() -> new AssertionError("should parse: " + s));
    }

    @Test
    void parsesIpv4() {
        assertEquals("1.2.3.4", ip("1.2.3.4").toString());
        assertEquals(0L, ip("0.0.0.0").lo());
        assertEquals(0xFFFFFFFFL, ip("255.255.255.255").lo());
        assertTrue(ip(" 10.0.0.1 ").isV4());
    }

    @Test
    void rejectsBadIpv4AndHostNames() {
        for (String s : new String[]{"", "1.2.3", "1.2.3.4.5", "256.1.1.1", "1.2.3.-1", "1..2.3", "1.2.3.4/24", "a.b.c.d",
                "localhost", "example.com", "1.2.3.4 ", "01234.1.1.1", "1.2.3.4x"}) {
            if (s.equals("1.2.3.4 ")) {
                continue; // trimmed, valid
            }
            assertFalse(IpAddress.parse(s).isPresent(), s);
        }
    }

    @Test
    void parsesIpv6Forms() {
        assertEquals("2001:db8::1", ip("2001:DB8:0:0:0:0:0:1").toString());
        assertEquals("::", ip("::").toString());
        assertEquals("::1", ip("::1").toString());
        assertEquals("fe80::", ip("fe80::").toString());
        assertEquals("1:2:3:4:5:6:7:8", ip("1:2:3:4:5:6:7:8").toString());
        assertEquals("1:2:3:4:5:6:7:0", ip("1:2:3:4:5:6:7::").toString());
        assertEquals(ip("2001:db8::c000:280"), ip("2001:db8::192.0.2.128"));
        assertEquals(-1L, ip("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff").hi());
    }

    @Test
    void rejectsBadIpv6() {
        for (String s : new String[]{":", ":::", "1:2:3:4:5:6:7:8:9", "1::2::3", "12345::", "g::1", "1:2:3:4:5:6:7:",
                ":1:2:3:4:5:6:7", "1:2:3:4:5:6:7:8::", "[::1]", "fe80::1%eth0", "::1.2.3", "::256.1.1.1",
                "1:2:3:4:5:6:7:1.2.3.4"}) {
            assertFalse(IpAddress.parse(s).isPresent(), s);
        }
    }

    @Test
    void ipv4MappedBecomesIpv4() {
        IpAddress a = ip("::ffff:1.2.3.4");
        assertTrue(a.isV4());
        assertEquals("1.2.3.4", a.toString());
        assertEquals(a, ip("::ffff:102:304"));
    }

    @Test
    void fromInetAddress() throws Exception {
        assertEquals(ip("192.168.1.20"), IpAddress.of(InetAddress.getByName("192.168.1.20")));
        assertEquals(ip("2001:db8::5"), IpAddress.of(InetAddress.getByName("2001:db8::5")));
        assertTrue(IpAddress.of(InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 8, 8, 8, 8})).isV4());
    }

    @Test
    void v4AndV6WithSameBitsDiffer() {
        assertFalse(ip("0.0.0.1").equals(ip("::1")));
    }
}
