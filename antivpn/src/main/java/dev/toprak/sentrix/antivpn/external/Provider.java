package dev.toprak.sentrix.antivpn.external;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.IpAddress;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;

/** A third-party lookup service. Only used when the owner turned it on in config.yml. */
public interface Provider {

    /** @return short id ({@code proxycheck}, {@code ip-api}) */
    String name();

    /**
     * Looks an address up. Called from a background thread.
     *
     * @param ip      the address (never a private one)
     * @param timeout time allowed
     * @return what the service says
     * @throws IOException on network/service errors; {@link RateLimitedException} when the service asks us to wait
     */
    Answer check(IpAddress ip, Duration timeout) throws IOException;

    /**
     * @param categories categories the service reported (empty = clean)
     * @param pauseFor   if not {@code null}, do not ask this service again for that long (quota used up)
     */
    record Answer(Set<Category> categories, Duration pauseFor) {
        /** Copies the set. */
        public Answer {
            categories = Set.copyOf(categories);
        }
    }

    /** The service refused because of its rate limit or quota. */
    final class RateLimitedException extends IOException {
        private final Duration wait;

        /**
         * @param message what the service said
         * @param wait    how long to wait
         */
        public RateLimitedException(String message, Duration wait) {
            super(message);
            this.wait = wait;
        }

        /** @return how long to wait before asking again */
        public Duration waitFor() {
            return wait;
        }
    }
}
