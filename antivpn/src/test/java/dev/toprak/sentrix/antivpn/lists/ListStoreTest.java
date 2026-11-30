package dev.toprak.sentrix.antivpn.lists;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.MutableClock;
import dev.toprak.sentrix.antivpn.TestHttp;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ListStoreTest {

    private static final String TOR = "https://example.test/tor";
    private static final String V4 = "https://example.test/vpn4";
    private static final String V6 = "https://example.test/vpn6";

    @TempDir
    File dir;
    private final TestHttp http = new TestHttp();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));
    private final List<String> log = new ArrayList<>();
    private Logger logger;

    @BeforeEach
    void setUp() {
        logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { log.add(r.getLevel() + " " + r.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        http.put(TOR, 200, "185.220.101.1\n185.220.101.2\n");
        http.put(V4, 200, "203.0.113.0/24\n");
        http.put(V6, 200, "2001:db8::/32\n");
    }

    private List<ListSource> sources() {
        return List.of(
                new ListSource("tor", Category.TOR, List.of(TOR), Duration.ofHours(3), true, ListSource.Format.PLAIN),
                new ListSource("vpn", Category.VPN, List.of(V4, V6), Duration.ofHours(24), true, ListSource.Format.PLAIN),
                new ListSource("off", Category.VPN, List.of("https://example.test/off"), Duration.ofHours(1), false,
                        ListSource.Format.PLAIN));
    }

    private static boolean matches(ListStore store, String ip, Category c) {
        IpAddress a = IpAddress.parse(ip).orElseThrow();
        return store.entries().stream().anyMatch(e -> e.category() == c && e.ranges().contains(a));
    }

    @Test
    void downloadsCachesAndMatchesBothFamilies() {
        ListStore store = new ListStore(new File(dir, "lists"), http, clock, logger);
        store.configure(sources(), Map.of());
        assertTrue(store.entries().isEmpty());
        assertEquals(2, store.refresh(false));
        assertTrue(matches(store, "185.220.101.2", Category.TOR));
        assertTrue(matches(store, "203.0.113.77", Category.VPN));
        assertTrue(matches(store, "2001:db8:5::1", Category.VPN));
        assertFalse(matches(store, "8.8.8.8", Category.VPN));
        assertTrue(new File(dir, "lists/tor.txt").isFile());
        assertTrue(new File(dir, "lists/vpn.txt").isFile());
        assertFalse(http.requested.contains("https://example.test/off"), "disabled list must not be downloaded");
    }

    @Test
    void notDueListsAreNotDownloadedAgain() {
        ListStore store = new ListStore(new File(dir, "lists"), http, clock, logger);
        store.configure(sources(), Map.of());
        store.refresh(false);
        int before = http.requested.size();
        clock.advance(Duration.ofHours(1));
        assertEquals(0, store.refresh(false));
        assertEquals(before, http.requested.size());
        clock.advance(Duration.ofHours(2)); // tor is 3 h old now, vpn not
        assertEquals(1, store.refresh(false));
        assertEquals(before + 1, http.requested.size());
        assertEquals(TOR, http.requested.get(http.requested.size() - 1));
    }

    @Test
    void offlineStartUsesTheSavedCopyWithoutCrashing() {
        ListStore first = new ListStore(new File(dir, "lists"), http, clock, logger);
        first.configure(sources(), Map.of());
        first.refresh(false);

        http.offline = true;
        clock.advance(Duration.ofDays(2));
        ListStore second = new ListStore(new File(dir, "lists"), http, clock, logger);
        second.configure(sources(), Map.of());
        assertTrue(matches(second, "185.220.101.1", Category.TOR), "saved copy is used before any download");
        assertEquals(0, second.refresh(false));
        assertTrue(matches(second, "185.220.101.1", Category.TOR), "failed download keeps the saved copy");
        assertTrue(log.stream().anyMatch(l -> l.startsWith("WARNING Could not download list tor") && l.contains("keeping the copy")),
                log.toString());
        ListStore.SourceStatus st = second.status().get(0);
        assertNotNull(st.lastError());
        assertNotNull(st.updated());
    }

    @Test
    void offlineWithoutSavedCopyIsEmptyAndRetriedLater() {
        http.offline = true;
        ListStore store = new ListStore(new File(dir, "lists"), http, clock, logger);
        store.configure(sources(), Map.of());
        assertEquals(0, store.refresh(false));
        assertTrue(store.entries().isEmpty());
        assertTrue(log.stream().anyMatch(l -> l.contains("no saved copy")), log.toString());
        int attempts = http.requested.size();
        clock.advance(Duration.ofMinutes(10));
        store.refresh(false);
        assertEquals(attempts, http.requested.size(), "no retry within 30 minutes");
        http.offline = false;
        clock.advance(Duration.ofMinutes(25));
        assertEquals(2, store.refresh(false));
        assertTrue(matches(store, "185.220.101.1", Category.TOR));
        assertNull(store.status().get(0).lastError());
    }

    @Test
    void badDownloadIsRejectedAndOldCopyKept() throws Exception {
        ListStore store = new ListStore(new File(dir, "lists"), http, clock, logger);
        store.configure(sources(), Map.of());
        store.refresh(false);
        String saved = Files.readString(new File(dir, "lists/vpn.txt").toPath());
        // one of the two URLs now serves a captive-portal page, the other a 503
        http.put(V4, 200, "<html>\n<body>login first</body>\n</html>\n");
        http.put(TOR, 503, "busy");
        assertEquals(0, store.refresh(true));
        assertEquals(saved, Files.readString(new File(dir, "lists/vpn.txt").toPath()));
        assertTrue(matches(store, "203.0.113.1", Category.VPN));
        assertTrue(matches(store, "185.220.101.1", Category.TOR));
    }

    @Test
    void refreshedListReplacesTheOldOne() {
        ListStore store = new ListStore(new File(dir, "lists"), http, clock, logger);
        store.configure(sources(), Map.of());
        store.refresh(false);
        http.put(TOR, 200, "198.51.100.9\n");
        clock.advance(Duration.ofHours(4));
        store.refresh(false);
        assertTrue(matches(store, "198.51.100.9", Category.TOR));
        assertFalse(matches(store, "185.220.101.1", Category.TOR));
    }
}
