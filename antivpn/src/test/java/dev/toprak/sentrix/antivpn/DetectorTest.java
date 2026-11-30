package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.external.ExternalChecker;
import dev.toprak.sentrix.antivpn.external.Provider;
import dev.toprak.sentrix.antivpn.lists.ListEntry;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DetectorTest {

    @TempDir
    File dir;
    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow();
    }

    private static IpRangeSet set(String... e) {
        IpRangeSet.Builder b = IpRangeSet.builder();
        for (String s : e) {
            b.add(s);
        }
        return b.build();
    }

    private static Logger quiet() {
        Logger l = Logger.getAnonymousLogger();
        l.setUseParentHandlers(false);
        return l;
    }

    private final List<ListEntry> lists = List.of(
            new ListEntry("x4bnet-datacenter", Category.DATACENTER, set("203.0.113.0/24", "198.51.100.0/24", "2001:db8::/32")),
            new ListEntry("x4bnet-vpn", Category.VPN, set("203.0.113.128/25")),
            new ListEntry("tor", Category.TOR, set("203.0.113.200")));

    private Detector detector(Map<Category, IpRangeSet> custom, AllowList allow, ExternalChecker ext) {
        return new Detector(() -> lists, () -> custom, allow, () -> ext);
    }

    private AllowList allow(List<String> players, List<String> addresses) {
        AllowList a = new AllowList(new File(dir, "allowlist.yml"), quiet());
        a.load(players, addresses);
        return a;
    }

    @Test
    void precedenceTorThenVpnThenDatacenter() {
        Detector d = detector(Map.of(), allow(List.of(), List.of()), null);
        Verdict tor = d.check(ip("203.0.113.200"), null, "a", false, Duration.ZERO);
        assertEquals(Category.TOR, tor.category());
        assertEquals("tor", tor.source());
        assertEquals(Category.VPN, d.check(ip("203.0.113.150"), null, "a", false, Duration.ZERO).category());
        assertEquals(Category.DATACENTER, d.check(ip("203.0.113.5"), null, "a", false, Duration.ZERO).category());
        assertEquals(Category.DATACENTER, d.check(ip("2001:db8::77"), null, "a", false, Duration.ZERO).category());
        assertFalse(d.check(ip("8.8.8.8"), null, "a", false, Duration.ZERO).detected());
    }

    @Test
    void privateAddressesWinOverEveryListIncludingCustom() {
        Map<Category, IpRangeSet> custom = new EnumMap<>(Category.class);
        custom.put(Category.TOR, set("0.0.0.0/0", "::/0"));
        Detector d = detector(custom, allow(List.of(), List.of()), null);
        for (String s : new String[]{"127.0.0.1", "192.168.1.8", "10.1.2.3", "100.64.5.5", "172.20.0.1", "::1", "fd00::5"}) {
            Verdict v = d.check(ip(s), null, "a", true, Duration.ZERO);
            assertTrue(v.privateAddress(), s);
            assertFalse(v.detected(), s);
        }
        assertEquals(Category.TOR, d.check(ip("8.8.8.8"), null, "a", false, Duration.ZERO).category());
    }

    @Test
    void customRangesComeFirstWithinACategory() {
        Map<Category, IpRangeSet> custom = new EnumMap<>(Category.class);
        custom.put(Category.DATACENTER, set("203.0.113.5"));
        Verdict v = detector(custom, allow(List.of(), List.of()), null).check(ip("203.0.113.5"), null, "a", false, Duration.ZERO);
        assertEquals("custom", v.source());
    }

    @Test
    void allowListKeepsTheDetectionButAllows() throws Exception {
        UUID id = UUID.randomUUID();
        Settings s = Settings.parse(BundledResourcesTest.load("config.yml"), w -> { });
        Detector d = detector(Map.of(), allow(List.of("Steve", id.toString()), List.of("198.51.100.0/28")), null);
        Verdict byName = d.check(ip("203.0.113.200"), UUID.randomUUID(), "steve", false, Duration.ZERO);
        assertEquals("player", byName.allowedBy());
        assertEquals(Category.TOR, byName.category());
        assertEquals(Action.ALLOW, byName.action(s));
        assertEquals("player", d.check(ip("203.0.113.200"), id, "x", false, Duration.ZERO).allowedBy());
        assertEquals("address", d.check(ip("198.51.100.3"), null, "x", false, Duration.ZERO).allowedBy());
        assertNull(d.check(ip("198.51.100.30"), null, "x", false, Duration.ZERO).allowedBy());
        assertEquals(Action.KICK, d.check(ip("203.0.113.200"), null, "alex", false, Duration.ZERO).action(s));
    }

    @Test
    void servicesAreOnlyAskedForUnmatchedPublicAddresses() {
        AtomicInteger calls = new AtomicInteger();
        Provider p = new Provider() {
            @Override public String name() { return "svc"; }
            @Override public Answer check(IpAddress ip, Duration timeout) {
                calls.incrementAndGet();
                return new Answer(Set.of(Category.DATACENTER), null);
            }
        };
        ExternalChecker ext = new ExternalChecker(List.of(new ExternalChecker.Slot(p, 0)), Duration.ofHours(1),
                new MutableClock(Instant.parse("2026-11-30T00:00:00Z")), quiet(), pool);
        Detector d = detector(Map.of(), allow(List.of("allowed"), List.of()), ext);
        d.check(ip("192.168.1.8"), null, "a", true, Duration.ofSeconds(1));
        d.check(ip("203.0.113.200"), null, "a", true, Duration.ofSeconds(1));
        d.check(ip("9.9.9.9"), null, "allowed", true, Duration.ofSeconds(1));
        d.check(ip("9.9.9.9"), null, "a", false, Duration.ofSeconds(1));
        assertEquals(0, calls.get(), "private, already listed, allow-listed or local-only checks never reach a service");
        Verdict v = d.check(ip("9.9.9.9"), null, "a", true, Duration.ofSeconds(1));
        assertEquals(1, calls.get());
        assertEquals(Category.DATACENTER, v.category());
        assertEquals("svc", v.source());
        assertTrue(v.externalAnswered());
    }
}
