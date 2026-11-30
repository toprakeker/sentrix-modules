package dev.toprak.sentrix.antivpn;

import java.util.Locale;
import java.util.Optional;

/** What kind of network an address belongs to. Declaration order is the precedence when several match. */
public enum Category {
    /** A Tor exit relay (exact list from the Tor Project). */
    TOR,
    /** A known VPN or proxy network. */
    VPN,
    /** A hosting / datacenter network (not a home or mobile connection). */
    DATACENTER;

    /** @return lower-case key used in config.yml and messages.yml */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param text {@code tor}, {@code vpn}, {@code datacenter} (also {@code proxy} and {@code hosting})
     * @return the category, or empty
     */
    public static Optional<Category> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "tor" -> Optional.of(TOR);
            case "vpn", "proxy" -> Optional.of(VPN);
            case "datacenter", "hosting", "datacentre" -> Optional.of(DATACENTER);
            default -> Optional.empty();
        };
    }
}
