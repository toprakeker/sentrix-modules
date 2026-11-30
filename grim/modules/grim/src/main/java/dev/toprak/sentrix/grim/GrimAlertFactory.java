package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.alert.Alert;
import dev.toprak.sentrix.api.alert.AlertSeverity;
import dev.toprak.sentrix.api.message.Messages;
import dev.toprak.sentrix.api.suspicion.FlagRecord;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Builds the staff alert for a player whose Grim flags pushed the suspicion score over the threshold. */
final class GrimAlertFactory {

    /** Turns a message key into plain text. */
    interface Text {
        String plain(String key, Map<String, String> placeholders);
    }

    private final Text text;
    private final Predicate<String> commandExists;

    /**
     * @param text          message lookup
     * @param commandExists {@code true} if a command label is registered (Watch needs /spectate, Modcheck /modcheck)
     */
    GrimAlertFactory(Text text, Predicate<String> commandExists) {
        this.text = text;
        this.commandExists = commandExists;
    }

    /**
     * @param id        player UUID
     * @param name      player name
     * @param score     suspicion score
     * @param threshold the threshold that was reached
     * @param flags     recent flags, newest first
     * @param severity  alert severity
     * @return the alert
     */
    Alert build(UUID id, String name, double score, double threshold, List<FlagRecord> flags, AlertSeverity severity) {
        Map<String, String> ph = Messages.placeholders("player", name);
        Alert.Builder b = Alert.builder(FlagProcessor.SOURCE, text.plain("grim.alert-title", ph))
                .player(id, name)
                .severity(severity)
                .detail(text.plain("grim.alert-score", Messages.placeholders(
                        "score", String.format(Locale.ROOT, "%.1f", score),
                        "threshold", String.format(Locale.ROOT, "%.1f", threshold))));
        String summary = summary(flags);
        if (!summary.isEmpty()) {
            b.detail(text.plain("grim.alert-checks", Messages.placeholders("checks", summary)));
        }
        if (commandExists.test("spectate")) {
            b.action(text.plain("grim.button-watch", ph), "/spectate " + name, text.plain("grim.button-watch-hover", ph));
        }
        b.action(text.plain("grim.button-freeze", ph), "/freeze " + name, text.plain("grim.button-freeze-hover", ph));
        if (commandExists.test("modcheck")) {
            b.action(text.plain("grim.button-modcheck", ph), "/modcheck " + name,
                    text.plain("grim.button-modcheck-hover", ph));
        }
        b.action(text.plain("grim.button-invsee", ph), "/invsee " + name, text.plain("grim.button-invsee-hover", ph));
        return b.build();
    }

    /**
     * @param flags recent flags, newest first
     * @return the Grim checks among them with a count, for example {@code "Reach x3, Timer x1"}; empty if none
     */
    static String summary(List<FlagRecord> flags) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (FlagRecord f : flags) {
            if (!FlagProcessor.SOURCE.equals(f.source())) {
                continue;
            }
            String reason = f.reason();
            int colon = reason.indexOf(':');
            counts.merge(colon > 0 ? reason.substring(0, colon) : reason, 1, Integer::sum);
        }
        StringBuilder sb = new StringBuilder();
        counts.forEach((check, n) -> {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(check).append(" x").append(n);
        });
        return sb.toString();
    }
}
