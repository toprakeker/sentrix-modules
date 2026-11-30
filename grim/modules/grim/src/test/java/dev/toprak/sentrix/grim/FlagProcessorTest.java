package dev.toprak.sentrix.grim;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlagProcessorTest {

    private record Report(UUID id, String name, String source, String reason, double weight) {
    }

    private final List<Report> reports = new ArrayList<>();
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private FlagProcessor processor;

    private FlagProcessor create(String weightsYaml) throws Exception {
        org.bukkit.configuration.file.YamlConfiguration cfg = new org.bukkit.configuration.file.YamlConfiguration();
        cfg.loadFromString(weightsYaml);
        GrimSettings settings = GrimSettings.parse(cfg, w -> { });
        return new FlagProcessor(settings, now::get, (id, name, source, reason, weight) -> {
            reports.add(new Report(id, name, source, reason, weight));
            return 0;
        });
    }

    @BeforeEach
    void setUp() throws Exception {
        processor = create("""
                suspicion:
                  default-weight: 1.0
                  cooldown-seconds: 5
                  weights: {Reach: 2.0}
                  ignore: [Exploit]
                """);
    }

    private FlagProcessor.Outcome flag(UUID id, String check, boolean cancelled, boolean exempt) {
        return processor.process(id, "name", check, 3.0, () -> "dist=3.4", cancelled, exempt);
    }

    @Test
    void reportsWithConfiguredWeightAndReason() {
        assertEquals(FlagProcessor.Outcome.REPORTED, flag(alice, "Reach", false, false));
        assertEquals(1, reports.size());
        Report r = reports.get(0);
        assertEquals("grim", r.source());
        assertEquals(2.0, r.weight());
        assertEquals("Reach: vl=3.0 dist=3.4", r.reason());
        assertEquals(alice, r.id());
    }

    @Test
    void defaultWeightForUnlistedChecks() {
        flag(alice, "Timer", false, false);
        assertEquals(1.0, reports.get(0).weight());
    }

    @Test
    void ignoredCancelledAndExemptFlagsAreDropped() {
        assertEquals(FlagProcessor.Outcome.IGNORED, flag(alice, "Exploit", false, false));
        assertEquals(FlagProcessor.Outcome.CANCELLED, flag(alice, "Reach", true, false));
        assertEquals(FlagProcessor.Outcome.EXEMPT, flag(alice, "Reach", false, true));
        assertTrue(reports.isEmpty());
    }

    @Test
    void cooldownThrottlesPerPlayerAndCheck() {
        assertEquals(FlagProcessor.Outcome.REPORTED, flag(alice, "Reach", false, false));
        now.addAndGet(1000);
        assertEquals(FlagProcessor.Outcome.COOLDOWN, flag(alice, "Reach", false, false));
        // another check and another player are independent
        assertEquals(FlagProcessor.Outcome.REPORTED, flag(alice, "Timer", false, false));
        assertEquals(FlagProcessor.Outcome.REPORTED, flag(bob, "Reach", false, false));
        assertEquals(3, reports.size());
    }

    @Test
    void floodOfOneCheckProducesOneReportPerCooldownWindow() {
        for (int i = 0; i < 1000; i++) {
            flag(alice, "Simulation", false, false);
            now.addAndGet(10); // 100 flags per second for 10 s
        }
        // 10 s of flags with a 5 s cooldown: at most 3 reports (t=0, 5 s, 10 s), never 1000
        assertTrue(reports.size() <= 3, "reports: " + reports.size());
        assertTrue(reports.size() >= 2);
    }

    @Test
    void suppressedFlagsAreCountedInTheNextReport() {
        flag(alice, "Reach", false, false);
        flag(alice, "Reach", false, false);
        flag(alice, "Reach", false, false);
        now.addAndGet(6000);
        flag(alice, "Reach", false, false);
        assertEquals(2, reports.size());
        assertTrue(reports.get(1).reason().contains("(+2 more)"), reports.get(1).reason());
    }

    @Test
    void checkNamesShareTheGateCaseInsensitively() {
        flag(alice, "Reach", false, false);
        assertEquals(FlagProcessor.Outcome.COOLDOWN, flag(alice, "REACH", false, false));
    }

    @Test
    void zeroCooldownReportsEverything() throws Exception {
        processor = create("suspicion: {cooldown-seconds: 0}");
        flag(alice, "Reach", false, false);
        flag(alice, "Reach", false, false);
        assertEquals(2, reports.size());
    }

    @Test
    void verboseTextIsOnlyReadForReportedFlagsAndTrimmed() {
        AtomicBoolean read = new AtomicBoolean();
        processor.process(alice, "a", "Reach", 1, () -> {
            read.set(true);
            return "x".repeat(200);
        }, false, false);
        assertTrue(read.get());
        assertTrue(reports.get(0).reason().endsWith("..."));
        assertTrue(reports.get(0).reason().length() < 120);
        read.set(false);
        processor.process(alice, "a", "Reach", 1, () -> {
            read.set(true);
            return "v";
        }, false, false);
        assertFalse(read.get(), "throttled flags must not build verbose text");
    }

    @Test
    void aFailingVerboseSupplierDoesNotLoseTheFlag() {
        processor.process(alice, "a", "Reach", 1, () -> {
            throw new IllegalStateException("boom");
        }, false, false);
        assertEquals(1, reports.size());
        assertEquals("Reach: vl=1.0", reports.get(0).reason());
    }

    @Test
    void forgetAndPruneDropState() {
        flag(alice, "Reach", false, false);
        flag(bob, "Reach", false, false);
        assertEquals(2, processor.trackedPlayers());
        processor.forget(alice);
        assertEquals(1, processor.trackedPlayers());
        now.addAndGet(10 * 60_000);
        processor.prune();
        assertEquals(0, processor.trackedPlayers());
        // after pruning the same flag reports again
        assertEquals(FlagProcessor.Outcome.REPORTED, flag(bob, "Reach", false, false));
    }

    @Test
    void manyThreadsNeverBreakTheGate() throws Exception {
        processor = create("suspicion: {cooldown-seconds: 3600}");
        Thread[] threads = new Thread[8];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                for (int n = 0; n < 500; n++) {
                    flag(alice, "Reach", false, false);
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) {
            t.join();
        }
        assertEquals(1, reports.size(), "only the first flag of a one hour window may pass");
    }
}
