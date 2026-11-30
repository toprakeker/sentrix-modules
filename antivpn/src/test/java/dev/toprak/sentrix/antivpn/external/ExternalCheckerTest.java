package dev.toprak.sentrix.antivpn.external;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.MutableClock;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalCheckerTest {

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));
    private final Logger logger = quiet();

    private static Logger quiet() {
        Logger l = Logger.getAnonymousLogger();
        l.setUseParentHandlers(false);
        return l;
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow();
    }

    /** Provider whose behaviour the test sets. */
    private static final class Fake implements Provider {
        final String name;
        final AtomicInteger calls = new AtomicInteger();
        volatile Set<Category> answer = Set.of();
        volatile long sleepMs;
        volatile IOException fail;
        volatile Duration pause;

        Fake(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Answer check(IpAddress ip, Duration timeout) throws IOException {
            calls.incrementAndGet();
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
            }
            if (fail != null) {
                throw fail;
            }
            return new Answer(answer, pause);
        }
    }

    @Test
    void answerIsCachedUntilTheTtlEnds() {
        Fake f = new Fake("a");
        f.answer = Set.of(Category.VPN);
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(f, 0)), Duration.ofHours(1), clock, logger, pool);
        ExternalChecker.Result r1 = c.check(ip("203.0.113.5"), Duration.ofSeconds(2));
        assertEquals(Set.of(Category.VPN), r1.categories());
        assertFalse(r1.cached());
        ExternalChecker.Result r2 = c.check(ip("203.0.113.5"), Duration.ofSeconds(2));
        assertTrue(r2.cached());
        assertEquals(1, f.calls.get());
        clock.advance(Duration.ofMinutes(61));
        c.check(ip("203.0.113.5"), Duration.ofSeconds(2));
        assertEquals(2, f.calls.get());
    }

    @Test
    void timeoutFailsOpenAndIsNotCached() {
        Fake f = new Fake("slow");
        f.sleepMs = 3000;
        f.answer = Set.of(Category.TOR);
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(f, 0)), Duration.ofHours(1), clock, logger, pool);
        long t0 = System.nanoTime();
        ExternalChecker.Result r = c.check(ip("203.0.113.6"), Duration.ofMillis(200));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertFalse(r.answered());
        assertTrue(r.categories().isEmpty());
        assertTrue(ms < 1500, "waited " + ms + " ms");
        assertEquals(0, c.cacheSize());
    }

    @Test
    void errorFailsOpen() {
        Fake f = new Fake("broken");
        f.fail = new IOException("HTTP 500");
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(f, 0)), Duration.ofHours(1), clock, logger, pool);
        ExternalChecker.Result r = c.check(ip("203.0.113.7"), Duration.ofSeconds(1));
        assertFalse(r.answered());
        assertTrue(r.categories().isEmpty());
    }

    @Test
    void rateLimitAnswerPausesTheService() {
        Fake f = new Fake("limited");
        f.fail = new Provider.RateLimitedException("HTTP 429", Duration.ofMinutes(5));
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(f, 0)), Duration.ofHours(1), clock, logger, pool);
        c.check(ip("203.0.113.8"), Duration.ofSeconds(1));
        assertNotNull(c.pausedUntil("limited"));
        f.fail = null;
        c.check(ip("203.0.113.9"), Duration.ofSeconds(1));
        assertEquals(1, f.calls.get(), "paused service is not asked");
        clock.advance(Duration.ofMinutes(6));
        assertTrue(c.check(ip("203.0.113.9"), Duration.ofSeconds(1)).answered());
        assertEquals(2, f.calls.get());
    }

    @Test
    void quotaHeaderPausesAfterASuccessfulAnswer() {
        Fake f = new Fake("ipapi");
        f.pause = Duration.ofSeconds(30);
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(f, 0)), Duration.ofHours(1), clock, logger, pool);
        assertTrue(c.check(ip("203.0.113.10"), Duration.ofSeconds(1)).answered());
        assertNotNull(c.pausedUntil("ipapi"));
        assertFalse(c.check(ip("203.0.113.11"), Duration.ofSeconds(1)).answered());
    }

    @Test
    void ownPerMinuteBudget() {
        Fake f = new Fake("budget");
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(f, 2)), Duration.ofHours(1), clock, logger, pool);
        c.check(ip("198.51.100.1"), Duration.ofSeconds(1));
        c.check(ip("198.51.100.2"), Duration.ofSeconds(1));
        assertFalse(c.check(ip("198.51.100.3"), Duration.ofSeconds(1)).answered());
        assertEquals(2, f.calls.get());
        clock.advance(Duration.ofMinutes(1));
        assertTrue(c.check(ip("198.51.100.3"), Duration.ofSeconds(1)).answered());
    }

    @Test
    void answersOfSeveralServicesAreJoined() {
        Fake a = new Fake("a");
        a.answer = Set.of(Category.DATACENTER);
        Fake b = new Fake("b");
        b.answer = Set.of(Category.VPN);
        Fake dead = new Fake("dead");
        dead.fail = new IOException("down");
        ExternalChecker c = new ExternalChecker(List.of(new ExternalChecker.Slot(a, 0), new ExternalChecker.Slot(b, 0),
                new ExternalChecker.Slot(dead, 0)), Duration.ofHours(1), clock, logger, pool);
        ExternalChecker.Result r = c.check(ip("198.51.100.50"), Duration.ofSeconds(1));
        assertEquals(Set.of(Category.DATACENTER, Category.VPN), r.categories());
        assertEquals(List.of("a", "b"), r.answeredBy());
    }
}
