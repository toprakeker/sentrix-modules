package dev.toprak.sentrix.antivpn.external;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.IpAddress;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;

/**
 * Asks the enabled third-party services about an address, with a per-address cache, a per-service request budget, the
 * services' own rate-limit answers and a hard timeout. Any failure counts as "no answer": a player is never refused
 * because a service was slow or down (fail-open).
 */
public final class ExternalChecker {

    /** Cache entries beyond this are dropped (expired first, then all). */
    static final int MAX_CACHE = 20_000;

    /**
     * Result of a lookup.
     *
     * @param categories union of what the answering services said
     * @param answeredBy services that answered (empty = nobody answered: unknown, treated as clean)
     * @param cached     true if the result came from the cache
     */
    public record Result(Set<Category> categories, List<String> answeredBy, boolean cached) {
        /** Copies the collections. */
        public Result {
            categories = categories.isEmpty() ? Set.of() : Set.copyOf(categories);
            answeredBy = List.copyOf(answeredBy);
        }

        /** @return true if at least one service answered */
        public boolean answered() {
            return !answeredBy.isEmpty();
        }
    }

    /**
     * @param provider      the service
     * @param maxPerMinute  own request budget per minute (0 = no own limit)
     */
    public record Slot(Provider provider, int maxPerMinute) {
    }

    private record Cached(Result result, Instant expires) {
    }

    private static final class State {
        volatile Instant pausedUntil = Instant.EPOCH;
        long windowMinute = -1;
        int usedInWindow;
        Instant lastWarning = Instant.EPOCH;
    }

    private final List<Slot> slots;
    private final Duration cacheTtl;
    private final Clock clock;
    private final Logger logger;
    private final ExecutorService executor;
    private final Map<String, State> states = new LinkedHashMap<>();
    private final Map<IpAddress, Cached> cache = new ConcurrentHashMap<>();

    /**
     * @param slots    the enabled services
     * @param cacheTtl how long an answer is reused
     * @param clock    clock (tests)
     * @param logger   logger
     * @param executor runs the HTTP requests
     */
    public ExternalChecker(List<Slot> slots, Duration cacheTtl, Clock clock, Logger logger, ExecutorService executor) {
        this.slots = List.copyOf(slots);
        this.cacheTtl = cacheTtl;
        this.clock = clock;
        this.logger = logger;
        this.executor = executor;
        for (Slot s : this.slots) {
            states.put(s.provider().name(), new State());
        }
    }

    /** @return true if at least one service is enabled */
    public boolean enabled() {
        return !slots.isEmpty();
    }

    /** @return names of the enabled services */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        slots.forEach(s -> out.add(s.provider().name()));
        return out;
    }

    /** @return number of cached addresses */
    public int cacheSize() {
        return cache.size();
    }

    /**
     * @param name service name
     * @return when the service may be asked again, or {@code null} if it is not paused
     */
    public Instant pausedUntil(String name) {
        State st = states.get(name);
        return st == null || !st.pausedUntil.isAfter(clock.instant()) ? null : st.pausedUntil;
    }

    /**
     * Looks an address up. Blocks the calling thread for at most {@code timeout}; call it from an async thread.
     *
     * @param ip      a public address
     * @param timeout total time allowed
     * @return the result; {@link Result#answered()} is false when no service could answer
     */
    public Result check(IpAddress ip, Duration timeout) {
        Instant now = clock.instant();
        Cached c = cache.get(ip);
        if (c != null && c.expires().isAfter(now)) {
            return new Result(c.result().categories(), c.result().answeredBy(), true);
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        Map<Slot, Future<Provider.Answer>> running = new LinkedHashMap<>();
        for (Slot slot : slots) {
            if (!take(slot, now)) {
                continue;
            }
            running.put(slot, executor.submit(() -> slot.provider().check(ip, timeout)));
        }
        Set<Category> categories = EnumSet.noneOf(Category.class);
        List<String> answered = new ArrayList<>();
        for (Map.Entry<Slot, Future<Provider.Answer>> e : running.entrySet()) {
            String name = e.getKey().provider().name();
            State st = states.get(name);
            try {
                long left = Math.max(1, deadline - System.nanoTime());
                Provider.Answer a = e.getValue().get(left, TimeUnit.NANOSECONDS);
                categories.addAll(a.categories());
                answered.add(name);
                if (a.pauseFor() != null) {
                    st.pausedUntil = clock.instant().plus(a.pauseFor());
                }
            } catch (TimeoutException ex) {
                e.getValue().cancel(true);
                warn(st, name + " did not answer within " + timeout.toMillis() + " ms: letting the player in (fail-open).");
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof Provider.RateLimitedException rl) {
                    st.pausedUntil = clock.instant().plus(rl.waitFor());
                    warn(st, name + " rate limit reached (" + rl.getMessage() + "): not asking it for "
                            + rl.waitFor().toMinutes() + " min.");
                } else {
                    warn(st, name + " lookup failed (" + cause + "): letting the player in (fail-open).");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        Result result = new Result(categories, answered, false);
        if (result.answered()) {
            if (cache.size() >= MAX_CACHE) {
                Instant t = clock.instant();
                cache.values().removeIf(x -> !x.expires().isAfter(t));
                if (cache.size() >= MAX_CACHE) {
                    cache.clear();
                }
            }
            cache.put(ip, new Cached(result, clock.instant().plus(cacheTtl)));
        }
        return result;
    }

    /** @return false if the service is paused or its own per-minute budget is used up */
    private synchronized boolean take(Slot slot, Instant now) {
        State st = states.get(slot.provider().name());
        if (st.pausedUntil.isAfter(now)) {
            return false;
        }
        if (slot.maxPerMinute() <= 0) {
            return true;
        }
        long minute = now.getEpochSecond() / 60;
        if (minute != st.windowMinute) {
            st.windowMinute = minute;
            st.usedInWindow = 0;
        }
        if (st.usedInWindow >= slot.maxPerMinute()) {
            warn(st, slot.provider().name() + ": " + slot.maxPerMinute() + " lookups this minute already, skipping "
                    + "until the next minute.");
            return false;
        }
        st.usedInWindow++;
        return true;
    }

    /** One warning per service per minute, so a dead service cannot flood the console. */
    private void warn(State st, String line) {
        Instant now = clock.instant();
        synchronized (st) {
            if (Duration.between(st.lastWarning, now).compareTo(Duration.ofMinutes(1)) < 0) {
                return;
            }
            st.lastWarning = now;
        }
        logger.warning(line);
    }
}
