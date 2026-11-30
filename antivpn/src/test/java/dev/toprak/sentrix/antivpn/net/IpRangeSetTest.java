package dev.toprak.sentrix.antivpn.net;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpRangeSetTest {

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow();
    }

    private static IpRangeSet set(String... entries) {
        IpRangeSet.Builder b = IpRangeSet.builder();
        for (String e : entries) {
            assertTrue(b.add(e), e);
        }
        return b.build();
    }

    @Test
    void ipv4CidrBoundaries() {
        IpRangeSet s = set("10.1.2.0/24");
        assertTrue(s.contains(ip("10.1.2.0")));
        assertTrue(s.contains(ip("10.1.2.255")));
        assertFalse(s.contains(ip("10.1.1.255")));
        assertFalse(s.contains(ip("10.1.3.0")));
    }

    @Test
    void singleAddressAndSlash32() {
        IpRangeSet s = set("1.2.3.4", "5.6.7.8/32");
        assertTrue(s.contains(ip("1.2.3.4")));
        assertFalse(s.contains(ip("1.2.3.5")));
        assertTrue(s.contains(ip("5.6.7.8")));
        assertFalse(s.contains(ip("5.6.7.7")));
    }

    @Test
    void slashZeroCoversOnlyItsFamily() {
        IpRangeSet v4all = set("0.0.0.0/0");
        assertTrue(v4all.contains(ip("0.0.0.0")));
        assertTrue(v4all.contains(ip("255.255.255.255")));
        assertFalse(v4all.contains(ip("::1")));
        IpRangeSet v6all = set("::/0");
        assertTrue(v6all.contains(ip("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff")));
        assertTrue(v6all.contains(ip("::")));
        assertFalse(v6all.contains(ip("1.1.1.1")));
    }

    @Test
    void hostBitsAreMasked() {
        IpRangeSet s = set("10.9.8.7/8");
        assertTrue(s.contains(ip("10.0.0.0")));
        assertTrue(s.contains(ip("10.255.255.255")));
        assertFalse(s.contains(ip("11.0.0.0")));
    }

    @Test
    void rejectsBadCidrs() {
        IpRangeSet.Builder b = IpRangeSet.builder();
        for (String s : new String[]{"1.2.3.4/33", "1.2.3.4/", "1.2.3.4/-1", "1.2.3.4/a", "::/129", "foo", "",
                "1.2.3.4/24/1", "1.2.3.4/0024"}) {
            assertFalse(b.add(s), s);
        }
        assertTrue(b.build().isEmpty());
    }

    @Test
    void overlappingAndAdjacentRangesMerge() {
        IpRangeSet s = set("10.0.0.0/25", "10.0.0.128/25", "10.0.0.64/26", "10.0.1.0/24", "10.0.3.0/24");
        assertEquals(2, s.v4Ranges());
        assertTrue(s.contains(ip("10.0.1.255")));
        assertFalse(s.contains(ip("10.0.2.0")));
        assertTrue(s.contains(ip("10.0.3.17")));
    }

    @Test
    void ipv6CidrBoundaries() {
        IpRangeSet s = set("2001:db8::/32", "2a00:1450:4001::/48", "fe80::1/128");
        assertTrue(s.contains(ip("2001:db8::")));
        assertTrue(s.contains(ip("2001:db8:ffff:ffff:ffff:ffff:ffff:ffff")));
        assertFalse(s.contains(ip("2001:db9::")));
        assertFalse(s.contains(ip("2001:db7:ffff:ffff:ffff:ffff:ffff:ffff")));
        assertTrue(s.contains(ip("2a00:1450:4001:ffff::1")));
        assertFalse(s.contains(ip("2a00:1450:4002::")));
        assertTrue(s.contains(ip("fe80::1")));
        assertFalse(s.contains(ip("fe80::2")));
    }

    @Test
    void ipv6PrefixesAround64() {
        IpRangeSet s64 = set("2001:db8:1:2::/64");
        assertTrue(s64.contains(ip("2001:db8:1:2:ffff:ffff:ffff:ffff")));
        assertFalse(s64.contains(ip("2001:db8:1:3::")));
        IpRangeSet s65 = set("2001:db8:1:2:8000::/65");
        assertTrue(s65.contains(ip("2001:db8:1:2:8000::")));
        assertFalse(s65.contains(ip("2001:db8:1:2:7fff:ffff:ffff:ffff")));
        IpRangeSet s63 = set("2001:db8:1:2::/63");
        assertTrue(s63.contains(ip("2001:db8:1:3:1::")));
        assertFalse(s63.contains(ip("2001:db8:1:4::")));
    }

    @Test
    void ipv6HighBitAddressesCompareUnsigned() {
        IpRangeSet s = set("8000::/1");
        assertTrue(s.contains(ip("ffff::")));
        assertTrue(s.contains(ip("8000::")));
        assertFalse(s.contains(ip("7fff:ffff:ffff:ffff:ffff:ffff:ffff:ffff")));
        IpRangeSet t = set("::8000:0:0:0/65");
        assertTrue(t.contains(ip("::8000:0:0:1")));
        assertFalse(t.contains(ip("::7fff:0:0:1")));
    }

    @Test
    void ipv6AdjacentMergeAcrossTheLowWord() {
        IpRangeSet s = set("2001:db8:0:0::/64", "2001:db8:0:1::/64", "::/128", "::1/128");
        assertEquals(2, s.v6Ranges());
        assertTrue(s.contains(ip("2001:db8:0:1::5")));
        IpRangeSet all = set("8000::/1", "::/1");
        assertEquals(1, all.v6Ranges());
    }

    @Test
    void ipv4MappedCidrMatchesIpv4() {
        IpRangeSet s = set("::ffff:192.0.2.0/120");
        assertTrue(s.contains(ip("192.0.2.77")));
        assertFalse(s.contains(ip("192.0.3.1")));
        assertFalse(IpRangeSet.builder().add("::ffff:1.2.3.4/90"));
    }

    @Test
    void emptySetMatchesNothing() {
        assertFalse(IpRangeSet.EMPTY.contains(ip("1.1.1.1")));
        assertFalse(IpRangeSet.EMPTY.contains(ip("::1")));
    }

    @Test
    void randomizedAgainstLinearScan() {
        Random r = new Random(42);
        long[][] ranges = new long[300][];
        IpRangeSet.Builder b = IpRangeSet.builder();
        for (int i = 0; i < ranges.length; i++) {
            long base = r.nextInt(1 << 20) & 0xFFFFFFFFL;
            int prefix = 20 + r.nextInt(13);
            long mask = (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            long start = (base << 12) & mask;
            long end = start | (~mask & 0xFFFFFFFFL);
            ranges[i] = new long[]{start, end};
            b.add(IpAddress.v4(start), IpAddress.v4(end));
        }
        IpRangeSet s = b.build();
        for (int i = 0; i < 20000; i++) {
            long x = (r.nextInt(1 << 20) & 0xFFFFFFFFL) << 12 | r.nextInt(4096);
            boolean expect = false;
            for (long[] rg : ranges) {
                if (x >= rg[0] && x <= rg[1]) {
                    expect = true;
                    break;
                }
            }
            assertEquals(expect, s.contains(IpAddress.v4(x)), "x=" + IpAddress.v4(x));
        }
    }

    @Test
    void addAllCopiesBothFamilies() {
        IpRangeSet a = set("1.0.0.0/8", "2001:db8::/32");
        IpRangeSet.Builder bb = IpRangeSet.builder().addAll(a);
        bb.add("9.9.9.9");
        IpRangeSet c = bb.build();
        assertTrue(c.contains(ip("1.5.5.5")));
        assertTrue(c.contains(ip("2001:db8::9")));
        assertTrue(c.contains(ip("9.9.9.9")));
    }
}
