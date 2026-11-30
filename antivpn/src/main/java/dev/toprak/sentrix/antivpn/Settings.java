package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.lists.ListSource;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;
import dev.toprak.sentrix.api.alert.AlertSeverity;
import org.bukkit.configuration.ConfigurationSection;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Parsed {@code config.yml}. Bad values fall back to the default with one warning each; parsing never throws.
 *
 * @param actions          what to do per category
 * @param kickBeforeJoin   refuse kick categories already before login (permissions cannot be checked then)
 * @param bypassPermission players with it are never kicked or flagged (checked after login)
 * @param weights          suspicion points per flagged category (0 = no report)
 * @param alertCooldown    per player and category, one alert per this time
 * @param alertOnKick      also alert staff when a connection is refused
 * @param showIpInAlerts   put the address into staff alerts (and the stored cases)
 * @param severity         alert severity
 * @param sources          downloadable lists
 * @param refreshCheck     how often the list ages are checked
 * @param custom           owner-maintained ranges per category
 * @param asnSource        the iptoasn source ({@code enabled=false} when ASN matching is off)
 * @param asns             ASN -> category
 * @param allowPlayers     names or UUIDs that are never acted on
 * @param allowCidrs       addresses / CIDRs that are never acted on
 * @param external         third-party lookups
 * @param logCleanJoins    log every join, not only detections
 * @param logFile          also append decisions to {@code decisions.log}
 */
public record Settings(Map<Category, Action> actions, boolean kickBeforeJoin, String bypassPermission,
                       Map<Category, Double> weights, Duration alertCooldown, boolean alertOnKick, boolean showIpInAlerts,
                       AlertSeverity severity, List<ListSource> sources, Duration refreshCheck,
                       Map<Category, IpRangeSet> custom, ListSource asnSource, Map<Integer, Category> asns,
                       List<String> allowPlayers, List<String> allowCidrs, External external,
                       boolean logCleanJoins, boolean logFile) {

    /** Default actions: see the README for why. */
    static final Map<Category, Action> DEFAULT_ACTIONS = Map.of(
            Category.TOR, Action.KICK, Category.VPN, Action.FLAG, Category.DATACENTER, Action.FLAG);
    static final Map<Category, Double> DEFAULT_WEIGHTS = Map.of(
            Category.TOR, 3.0, Category.VPN, 2.0, Category.DATACENTER, 1.0);

    /**
     * Third-party settings.
     *
     * @param timeout             time a login may wait for the services
     * @param cacheTtl            how long an answer is reused
     * @param proxycheck          proxycheck.io enabled
     * @param proxycheckKey       its key (may be empty)
     * @param proxycheckPerMinute own request budget
     * @param ipApi               ip-api.com enabled
     * @param ipApiKey            its pro key (may be empty: free endpoint)
     * @param ipApiPerMinute      own request budget
     */
    public record External(Duration timeout, Duration cacheTtl, boolean proxycheck, String proxycheckKey,
                           int proxycheckPerMinute, boolean ipApi, String ipApiKey, int ipApiPerMinute) {
        /** @return true if any service is on */
        public boolean any() {
            return proxycheck || ipApi;
        }
    }

    /**
     * @param category a category
     * @return its action
     */
    public Action action(Category category) {
        return actions.getOrDefault(category, Action.ALLOW);
    }

    /**
     * @param category a category
     * @return suspicion points when flagged
     */
    public double weight(Category category) {
        return weights.getOrDefault(category, 0.0);
    }

    /**
     * @param cfg  the loaded config (bundled file as defaults)
     * @param warn receives one line per bad value
     * @return the settings
     */
    public static Settings parse(ConfigurationSection cfg, Consumer<String> warn) {
        Map<Category, Action> actions = new EnumMap<>(Category.class);
        Map<Category, Double> weights = new EnumMap<>(Category.class);
        for (Category c : Category.values()) {
            String raw = cfg.getString("actions." + c.key());
            Action a = Action.parse(raw).orElse(null);
            if (a == null) {
                a = DEFAULT_ACTIONS.get(c);
                if (raw != null) {
                    warn.accept("actions." + c.key() + ": '" + raw + "' is not allow, flag or kick; using " + a.key() + ".");
                }
            }
            actions.put(c, a);
            Object w = cfg.get("flag.suspicion-points." + c.key());
            weights.put(c, w instanceof Number n ? Math.max(0, n.doubleValue()) : DEFAULT_WEIGHTS.get(c));
        }
        boolean kickBeforeJoin = cfg.getBoolean("kick-before-join", false);
        String bypass = cfg.getString("bypass-permission", "sentrix.antivpn.bypass");
        Duration cooldown = Duration.ofMinutes((long) Math.max(0, number(cfg, "flag.alert-cooldown-minutes", 60)));
        boolean alertOnKick = cfg.getBoolean("flag.alert-on-kick", true);
        boolean showIp = cfg.getBoolean("flag.show-ip-in-alerts", false);
        AlertSeverity severity = AlertSeverity.WARNING;
        String sev = cfg.getString("flag.severity", "WARNING");
        try {
            severity = AlertSeverity.valueOf(sev.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            warn.accept("flag.severity: '" + sev + "' is not INFO, WARNING or CRITICAL; using WARNING.");
        }

        List<ListSource> sources = new ArrayList<>();
        ConfigurationSection src = cfg.getConfigurationSection("lists.sources");
        if (src != null) {
            for (String name : src.getKeys(false)) {
                ConfigurationSection s = src.getConfigurationSection(name);
                if (s == null) {
                    continue;
                }
                if (!name.matches("[A-Za-z0-9_.-]{1,40}")) {
                    warn.accept("lists.sources." + name + ": use only letters, digits, - _ . in list names; skipped.");
                    continue;
                }
                Category cat = Category.parse(s.getString("category")).orElse(null);
                if (cat == null) {
                    warn.accept("lists.sources." + name + ".category: '" + s.getString("category")
                            + "' is not tor, vpn or datacenter; list skipped.");
                    continue;
                }
                List<String> urls = s.getStringList("urls");
                if (urls.isEmpty() && s.isString("url")) {
                    urls = List.of(s.getString("url"));
                }
                if (urls.isEmpty()) {
                    warn.accept("lists.sources." + name + ": no urls; list skipped.");
                    continue;
                }
                double hours = Math.max(1, number(s, "refresh-hours", 24));
                sources.add(new ListSource(name, cat, urls, Duration.ofMinutes((long) (hours * 60)),
                        s.getBoolean("enabled", true), ListSource.Format.PLAIN));
            }
        }
        Duration refreshCheck = Duration.ofMinutes((long) Math.max(5, number(cfg, "lists.check-every-minutes", 30)));

        Map<Category, IpRangeSet> custom = new EnumMap<>(Category.class);
        for (Category c : Category.values()) {
            IpRangeSet.Builder b = IpRangeSet.builder();
            for (String entry : cfg.getStringList("lists.custom." + c.key())) {
                if (!b.add(entry)) {
                    warn.accept("lists.custom." + c.key() + ": '" + entry + "' is not an address or CIDR; ignored.");
                }
            }
            custom.put(c, b.build());
        }

        boolean asnOn = cfg.getBoolean("asn.enabled", false);
        String asnUrl = cfg.getString("asn.url", "https://iptoasn.com/data/ip2asn-combined.tsv.gz");
        double asnHours = Math.max(24, number(cfg, "asn.refresh-hours", 168));
        Map<Integer, Category> asns = new LinkedHashMap<>();
        for (Category c : List.of(Category.DATACENTER, Category.VPN, Category.TOR)) { // later puts win: tor > vpn > dc
            for (String raw : cfg.getStringList("asn." + c.key())) {
                String digits = raw.trim().toUpperCase(Locale.ROOT).replaceFirst("^AS", "");
                try {
                    int n = Integer.parseInt(digits);
                    if (n <= 0) {
                        throw new NumberFormatException();
                    }
                    asns.put(n, c);
                } catch (NumberFormatException e) {
                    warn.accept("asn." + c.key() + ": '" + raw + "' is not an AS number (like AS16509); ignored.");
                }
            }
        }
        ListSource asnSource = new ListSource("ip2asn", Category.DATACENTER, List.of(asnUrl),
                Duration.ofMinutes((long) (asnHours * 60)), asnOn && !asns.isEmpty(), ListSource.Format.IP2ASN);
        if (asnOn && asns.isEmpty()) {
            warn.accept("asn.enabled is true but no AS numbers are listed under asn.vpn / asn.datacenter / asn.tor: "
                    + "nothing to match, the ASN database is not downloaded.");
        }

        List<String> allowPlayers = List.copyOf(cfg.getStringList("allow.players"));
        List<String> allowCidrs = new ArrayList<>();
        for (String c : cfg.getStringList("allow.addresses")) {
            if (IpRangeSet.parseCidr(c).isPresent()) {
                allowCidrs.add(c.trim());
            } else {
                warn.accept("allow.addresses: '" + c + "' is not an address or CIDR; ignored.");
            }
        }

        External external = new External(
                Duration.ofMillis((long) Math.max(200, number(cfg, "external.timeout-ms", 2500))),
                Duration.ofMinutes((long) Math.max(1, number(cfg, "external.cache-hours", 24) * 60)),
                cfg.getBoolean("external.proxycheck.enabled", false), cfg.getString("external.proxycheck.key", ""),
                (int) Math.max(0, number(cfg, "external.proxycheck.max-per-minute", 30)),
                cfg.getBoolean("external.ip-api.enabled", false), cfg.getString("external.ip-api.key", ""),
                (int) Math.max(0, number(cfg, "external.ip-api.max-per-minute", 40)));

        return new Settings(Map.copyOf(actions), kickBeforeJoin, bypass == null ? "" : bypass.trim(),
                Map.copyOf(weights), cooldown, alertOnKick, showIp, severity, List.copyOf(sources), refreshCheck,
                Map.copyOf(custom), asnSource, Map.copyOf(asns), allowPlayers, List.copyOf(allowCidrs), external,
                cfg.getBoolean("log.clean-joins", false), cfg.getBoolean("log.file", true));
    }

    private static double number(ConfigurationSection cfg, String path, double def) {
        Object o = cfg.get(path);
        return o instanceof Number n ? n.doubleValue() : def;
    }

    /** @return every downloadable source including the ASN database */
    public List<ListSource> allSources() {
        List<ListSource> out = new ArrayList<>(sources);
        out.add(asnSource);
        return out;
    }
}
