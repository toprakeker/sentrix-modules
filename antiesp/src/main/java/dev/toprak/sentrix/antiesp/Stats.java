package dev.toprak.sentrix.antiesp;

import java.util.concurrent.atomic.LongAdder;

/** Counters for {@code /sentrix antiesp status}. Totals since the module started. */
final class Stats {
    final LongAdder chunksMasked = new LongAdder();
    final LongAdder chunksReal = new LongAdder();
    final LongAdder maskNanos = new LongAdder();
    final LongAdder resends = new LongAdder();
    final LongAdder resendsSkipped = new LongAdder();
    final LongAdder packetsDropped = new LongAdder();
    final LongAdder blockEntitiesHidden = new LongAdder();
    final LongAdder blockEntitiesRevealed = new LongAdder();
    final LongAdder raycasts = new LongAdder();
    final LongAdder mainNanos = new LongAdder();
    final LongAdder mainTicks = new LongAdder();
    final LongAdder entityHides = new LongAdder();
    final LongAdder entityShows = new LongAdder();
    final LongAdder errors = new LongAdder();
    final LongAdder resendNanos = new LongAdder();
    /** Slowest tick of this module's main-thread work in the current minute and the previous one (nanoseconds). */
    private long peakNow;
    private long peakLast;
    private long peakTicks;

    /** Main thread: one tick's work took this long. */
    void tickTook(long nanos) {
        mainNanos.add(nanos);
        mainTicks.increment();
        peakNow = Math.max(peakNow, nanos);
        if (++peakTicks % 1200 == 0) {
            peakLast = peakNow;
            peakNow = 0;
        }
    }

    /** @return the slowest tick (ms) within roughly the last one to two minutes */
    double peakMillis() {
        return Math.max(peakNow, peakLast) / 1_000_000.0;
    }

    /** @return average microseconds the server needed for one chunk re-send */
    double resendMicros() {
        long n = resends.sum();
        return n == 0 ? 0 : resendNanos.sum() / 1000.0 / n;
    }

    /** @return average microseconds spent masking one chunk packet */
    double maskMicros() {
        long n = chunksMasked.sum() + chunksReal.sum();
        return n == 0 ? 0 : maskNanos.sum() / 1000.0 / n;
    }

    /** @return average milliseconds per server tick spent in this module's main-thread work */
    double mainMillisPerTick() {
        long t = mainTicks.sum();
        return t == 0 ? 0 : mainNanos.sum() / 1_000_000.0 / t;
    }
}
