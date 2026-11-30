package dev.toprak.sentrix.antivpn.lists;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ListParserTest {

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow();
    }

    @Test
    void plainListWithCommentsBlankLinesAndTrailingText() {
        String text = "# header\n\n1.2.3.4\n  5.6.7.0/24   # comment\n;semicolon comment\n2001:db8::/32\n"
                + "9.9.9.9,extra\nnot-an-ip\n\r\n10.0.0.0/8\tnote\n";
        ListParser.Parsed p = ListParser.plain("t", Category.VPN, text.getBytes(StandardCharsets.UTF_8));
        assertEquals(5, p.valid());
        assertEquals(1, p.invalid());
        assertTrue(p.plausible());
        ListEntry e = p.entries().get(0);
        assertEquals(Category.VPN, e.category());
        assertTrue(e.ranges().contains(ip("5.6.7.200")));
        assertTrue(e.ranges().contains(ip("2001:db8:1::1")));
        assertTrue(e.ranges().contains(ip("9.9.9.9")));
        assertTrue(e.ranges().contains(ip("10.1.1.1")));
    }

    @Test
    void htmlErrorPageIsNotPlausible() {
        String html = "<!DOCTYPE html>\n<html>\n<head><title>Blocked</title></head>\n<body>1.2.3.4</body>\n</html>\n";
        ListParser.Parsed p = ListParser.plain("t", Category.TOR, html.getBytes(StandardCharsets.UTF_8));
        assertFalse(p.plausible());
        assertFalse(ListParser.plain("t", Category.TOR, new byte[0]).plausible());
    }

    @Test
    void ip2asnKeepsOnlyListedAsns() throws Exception {
        String tsv = "1.0.0.0\t1.0.0.255\t13335\tUS\tCLOUDFLARENET\n"
                + "3.0.0.0\t3.0.255.255\t16509\tUS\tAMAZON-02\n"
                + "2600:1f00::\t2600:1fff:ffff:ffff:ffff:ffff:ffff:ffff\t16509\tUS\tAMAZON-02\n"
                + "5.0.0.0\t5.0.0.255\t0\tNone\tNot routed\n"
                + "broken line\n";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(tsv.getBytes(StandardCharsets.UTF_8));
        }
        ListParser.Parsed p = ListParser.ip2asn("ip2asn", Map.of(16509, Category.DATACENTER),
                new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(4, p.valid());
        assertEquals(1, p.invalid());
        assertEquals(1, p.entries().size());
        ListEntry e = p.entries().get(0);
        assertEquals("ip2asn AS16509", e.label());
        assertTrue(e.ranges().contains(ip("3.0.128.1")));
        assertTrue(e.ranges().contains(ip("2600:1f18::1")));
        assertFalse(e.ranges().contains(ip("1.0.0.1")));
    }
}
