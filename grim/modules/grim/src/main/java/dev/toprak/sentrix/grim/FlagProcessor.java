package dev.toprak.sentrix.grim;

import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Decides what a Grim flag becomes: ignored, throttled, or a suspicion report. Free of Grim and Bukkit types so it
 * can be tested; Grim calls it from netty threads, so everything here is thread-safe.
 */
final class FlagProcessor {

    /** What happened to one flag. */
    enum Outcome { REPORTED, EXEMPT, IGNORED, CANCELLED, COOLDOWN }

    /** Receiver of accepted flags (the Sentrix suspicion service). */
    interface Reporter {
        double report(UUID player, String name, String source, String reason, double weight);
    }

    static final String SOURCE = "grim";
    private static final int VERBOSE_LIMIT = 80;

    private static final class Gate {
        long lastReport = Long.MIN_VALUE;
        int suppressed;
        long lastSeen;
    }

    private final GrimSettings settings;
    private final LongSupplier clock;
    private final Reporter reporter;
    private final Map<UUID, Map<String, Gate>> gates = new ConcurrentHashMap<>();

    FlagProcessor(GrimSettings settings, LongSupplier clock, Reporter reporter) {
        this.settings = settings;
        this.clock = clock;
        this.reporter = reporter;
    }

    /**
     * Handles one Grim flag.
     *
     * @param id        player UUID
     * @param name      player name
     * @param check     Grim check name
     * @param violation the check's violation level after this flag
     * @param verbose   lazily built verbose text, only read when the flag is reported
     * @param cancelled {@code true} if another plugin cancelled the flag
     * @param exempt    {@code true} if the player holds the exempt permission
     * @return what was done
     */
    Outcome process(UUID id, String name, String check, double violation, Supplier<String> verbose,
                    boolean cancelled, boolean exempt) {
        if (cancelled) {
            return Outcome.CANCELLED;
        }
        if (exempt) {
            return Outcome.EXEMPT;
        }
        OptionalDouble weight = settings.weightFor(check);
        if (weight.isEmpty()) {
            return Outcome.IGNORED;
        }
        long now = clock.getAsLong();
        Gate gate = gates.computeIfAbsent(id, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(check.toLowerCase(Locale.ROOT), k -> new Gate());
        int more;
        synchronized (gate) {
            gate.lastSeen = now;
            if (gate.lastReport != Long.MIN_VALUE && now - gate.lastReport < settings.cooldownMillis()) {
                gate.suppressed++;
                return Outcome.COOLDOWN;
            }
            gate.lastReport = now;
            more = gate.suppressed;
            gate.suppressed = 0;
        }
        reporter.report(id, name, SOURCE, reason(check, violation, more, verbose), weight.getAsDouble());
        return Outcome.REPORTED;
    }

    private static String reason(String check, double violation, int more, Supplier<String> verbose) {
        StringBuilder sb = new StringBuilder(check).append(": vl=").append(String.format(Locale.ROOT, "%.1f", violation));
        if (more > 0) {
            sb.append(" (+").append(more).append(" more)");
        }
        String text = null;
        try {
            text = verbose == null ? null : verbose.get();
        } catch (RuntimeException ignored) {
            // verbose text is optional decoration
        }
        if (text != null && !text.isBlank()) {
            String t = text.strip().replace('\n', ' ');
            sb.append(' ').append(t.length() > VERBOSE_LIMIT ? t.substring(0, VERBOSE_LIMIT) + "..." : t);
        }
        return sb.toString();
    }

    /** @param id player that left; forgets their throttle state */
    void forget(UUID id) {
        gates.remove(id);
    }

    /** Drops throttle state that has not been touched for a long time. */
    void prune() {
        long limit = clock.getAsLong() - Math.max(settings.cooldownMillis() * 10, 60_000);
        gates.values().forEach(m -> m.values().removeIf(g -> {
            synchronized (g) {
                return g.lastSeen < limit;
            }
        }));
        gates.values().removeIf(Map::isEmpty);
    }

    /** @return number of players with throttle state (tests) */
    int trackedPlayers() {
        return gates.size();
    }
}
