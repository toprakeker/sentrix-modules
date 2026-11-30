package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.alert.AlertSeverity;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.Consumer;

/** The module's config.yml, parsed once. Check names are matched case-insensitively; {@code Name*} is a prefix. */
final class GrimSettings {

    private final String exemptPermission;
    private final double defaultWeight;
    private final long cooldownMillis;
    private final Map<String, Double> exactWeights;
    private final Map<String, Double> prefixWeights;
    private final Set<String> ignoredExact;
    private final Set<String> ignoredPrefixes;
    private final AlertSeverity severity;
    private final boolean autoModcheck;
    private final boolean autoDecoy;

    GrimSettings(String exemptPermission, double defaultWeight, long cooldownMillis, Map<String, Double> weights,
                 Set<String> ignore, AlertSeverity severity, boolean autoModcheck, boolean autoDecoy) {
        this.exemptPermission = exemptPermission == null ? "" : exemptPermission.trim();
        this.defaultWeight = defaultWeight;
        this.cooldownMillis = cooldownMillis;
        this.exactWeights = new HashMap<>();
        this.prefixWeights = new HashMap<>();
        this.ignoredExact = new HashSet<>();
        this.ignoredPrefixes = new HashSet<>();
        weights.forEach((name, weight) -> {
            String key = norm(name);
            if (key.endsWith("*")) {
                prefixWeights.put(key.substring(0, key.length() - 1), weight);
            } else {
                exactWeights.put(key, weight);
            }
        });
        for (String name : ignore) {
            String key = norm(name);
            if (key.endsWith("*")) {
                ignoredPrefixes.add(key.substring(0, key.length() - 1));
            } else {
                ignoredExact.add(key);
            }
        }
        this.severity = severity;
        this.autoModcheck = autoModcheck;
        this.autoDecoy = autoDecoy;
    }

    /**
     * Reads the module config.
     *
     * @param cfg  the module's config.yml
     * @param warn receives a line for every value that had to be replaced by a default
     * @return the settings
     */
    static GrimSettings parse(ConfigurationSection cfg, Consumer<String> warn) {
        double def = cfg.getDouble("suspicion.default-weight", 1.0);
        if (!(def > 0)) {
            warn.accept("suspicion.default-weight must be above 0; using 1.0");
            def = 1.0;
        }
        double cooldown = cfg.getDouble("suspicion.cooldown-seconds", 5);
        if (cooldown < 0) {
            warn.accept("suspicion.cooldown-seconds must not be negative; using 5");
            cooldown = 5;
        }
        Map<String, Double> weights = new HashMap<>();
        ConfigurationSection section = cfg.getConfigurationSection("suspicion.weights");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                if (section.isDouble(key) || section.isInt(key)) {
                    weights.put(key, section.getDouble(key));
                } else {
                    warn.accept("suspicion.weights." + key + " is not a number; ignored");
                }
            }
        }
        List<String> ignore = new ArrayList<>(cfg.getStringList("suspicion.ignore"));
        AlertSeverity severity;
        try {
            severity = AlertSeverity.valueOf(cfg.getString("alert.severity", "CRITICAL").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            warn.accept("alert.severity must be INFO, WARNING or CRITICAL; using CRITICAL");
            severity = AlertSeverity.CRITICAL;
        }
        return new GrimSettings(cfg.getString("exempt-permission", "grim.exempt"), def, Math.round(cooldown * 1000),
                weights, new HashSet<>(ignore), severity, cfg.getBoolean("auto.modcheck", false),
                cfg.getBoolean("auto.decoy", false));
    }

    /**
     * @param check Grim check name
     * @return the weight to report, empty if the check is ignored
     */
    OptionalDouble weightFor(String check) {
        String key = norm(check);
        if (ignoredExact.contains(key) || startsWithAny(ignoredPrefixes, key)) {
            return OptionalDouble.empty();
        }
        Double weight = exactWeights.get(key);
        if (weight == null) {
            int best = -1;
            for (Map.Entry<String, Double> e : prefixWeights.entrySet()) {
                if (key.startsWith(e.getKey()) && e.getKey().length() > best) {
                    best = e.getKey().length();
                    weight = e.getValue();
                }
            }
        }
        double w = weight == null ? defaultWeight : weight;
        return w > 0 ? OptionalDouble.of(w) : OptionalDouble.empty();
    }

    private static boolean startsWithAny(Set<String> prefixes, String key) {
        for (String p : prefixes) {
            if (key.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    String exemptPermission() {
        return exemptPermission;
    }

    long cooldownMillis() {
        return cooldownMillis;
    }

    AlertSeverity severity() {
        return severity;
    }

    boolean autoModcheck() {
        return autoModcheck;
    }

    boolean autoDecoy() {
        return autoDecoy;
    }
}
