package dev.toprak.sentrix.antivpn;

import java.util.Locale;
import java.util.Optional;

/** What happens to a player whose address falls into a category. */
public enum Action {
    /** Nothing (still logged). */
    ALLOW,
    /** The player joins; staff get an alert and the suspicion score goes up. */
    FLAG,
    /** The connection is refused with the generic kick message. */
    KICK;

    /** @return lower-case key used in config.yml */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param text {@code allow}, {@code flag} or {@code kick}
     * @return the action, or empty
     */
    public static Optional<Action> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(text.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
