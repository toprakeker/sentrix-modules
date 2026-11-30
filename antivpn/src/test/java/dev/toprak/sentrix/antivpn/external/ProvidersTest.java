package dev.toprak.sentrix.antivpn.external;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.TestHttp;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProvidersTest {

    private static final Duration T = Duration.ofSeconds(1);

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow();
    }

    @Test
    void proxycheckV3Detections() throws Exception {
        TestHttp http = new TestHttp();
        http.put("https://pc.test/v3/185.220.101.1?key=abc", 200, """
                {"status":"ok","185.220.101.1":{"network":{"asn":"AS1"},
                 "detections":{"proxy":true,"vpn":false,"tor":true,"hosting":true}}}""");
        http.put("https://pc.test/v3/8.8.4.4?key=abc", 200, """
                {"status":"ok","8.8.4.4":{"detections":{"proxy":false,"vpn":false,"tor":false,"hosting":false}}}""");
        ProxyCheckProvider p = new ProxyCheckProvider(http, "abc", "https://pc.test/v3/");
        assertEquals(Set.of(Category.TOR, Category.VPN, Category.DATACENTER), p.check(ip("185.220.101.1"), T).categories());
        assertTrue(p.check(ip("8.8.4.4"), T).categories().isEmpty());
    }

    @Test
    void proxycheckDeniedIsARateLimit() {
        TestHttp http = new TestHttp();
        http.put("https://pc.test/v3/1.2.3.4", 200, "{\"status\":\"denied\",\"message\":\"daily limit\"}");
        ProxyCheckProvider p = new ProxyCheckProvider(http, "", "https://pc.test/v3/");
        Provider.RateLimitedException e = assertThrows(Provider.RateLimitedException.class, () -> p.check(ip("1.2.3.4"), T));
        assertEquals(Duration.ofHours(1), e.waitFor());
    }

    @Test
    void proxycheckGarbageIsAnError() {
        TestHttp http = new TestHttp();
        http.put("https://pc.test/v3/1.2.3.4", 502, "<html>bad gateway</html>");
        ProxyCheckProvider p = new ProxyCheckProvider(http, "", "https://pc.test/v3/");
        assertThrows(IOException.class, () -> p.check(ip("1.2.3.4"), T));
    }

    @Test
    void ipApiFieldsAndQuotaHeaders() throws Exception {
        TestHttp http = new TestHttp();
        http.put("http://ia.test/json/3.3.3.3?fields=status,message,proxy,hosting", 200,
                "{\"status\":\"success\",\"proxy\":false,\"hosting\":true}",
                Map.of("X-Rl", List.of("44"), "X-Ttl", List.of("60")));
        http.put("http://ia.test/json/4.4.4.4?fields=status,message,proxy,hosting", 200,
                "{\"status\":\"success\",\"proxy\":true,\"hosting\":false}",
                Map.of("X-Rl", List.of("0"), "X-Ttl", List.of("17")));
        IpApiProvider p = new IpApiProvider(http, "", "http://ia.test/json/", "https://pro.ia.test/json/");
        Provider.Answer a = p.check(ip("3.3.3.3"), T);
        assertEquals(Set.of(Category.DATACENTER), a.categories());
        assertNull(a.pauseFor());
        Provider.Answer b = p.check(ip("4.4.4.4"), T);
        assertEquals(Set.of(Category.VPN), b.categories());
        assertEquals(Duration.ofSeconds(17), b.pauseFor());
    }

    @Test
    void ipApiUsesTheProEndpointWithAKey() throws Exception {
        TestHttp http = new TestHttp();
        http.put("https://pro.ia.test/json/2001:db8::1?fields=status,message,proxy,hosting&key=k%26y", 200,
                "{\"status\":\"success\",\"proxy\":false,\"hosting\":false}");
        IpApiProvider p = new IpApiProvider(http, "k&y", "http://ia.test/json/", "https://pro.ia.test/json/");
        assertTrue(p.check(ip("2001:db8::1"), T).categories().isEmpty());
    }

    @Test
    void ipApi429AndFail() {
        TestHttp http = new TestHttp();
        http.put("http://ia.test/json/5.5.5.5?fields=status,message,proxy,hosting", 429, "",
                Map.of("X-Ttl", List.of("40")));
        http.put("http://ia.test/json/6.6.6.6?fields=status,message,proxy,hosting", 200,
                "{\"status\":\"fail\",\"message\":\"reserved range\"}");
        IpApiProvider p = new IpApiProvider(http, "", "http://ia.test/json/", "https://pro.ia.test/json/");
        Provider.RateLimitedException e = assertThrows(Provider.RateLimitedException.class, () -> p.check(ip("5.5.5.5"), T));
        assertEquals(Duration.ofSeconds(40), e.waitFor());
        IOException f = assertThrows(IOException.class, () -> p.check(ip("6.6.6.6"), T));
        assertNotNull(f.getMessage());
        assertTrue(f.getMessage().contains("reserved range"));
    }
}
