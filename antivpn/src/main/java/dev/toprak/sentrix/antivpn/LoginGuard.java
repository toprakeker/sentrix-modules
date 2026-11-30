package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.net.IpAddress;
import dev.toprak.sentrix.api.alert.Alert;
import dev.toprak.sentrix.api.alert.AlertService;
import dev.toprak.sentrix.api.alert.AlertSeverity;
import dev.toprak.sentrix.api.message.Messages;
import dev.toprak.sentrix.api.suspicion.SuspicionService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The login flow. Permissions are not known before login, so the address is checked in
 * {@link AsyncPlayerPreLoginEvent} and the decision is kept until {@link PlayerJoinEvent}, where the bypass permission is
 * checked and the action (kick / flag) is applied. With {@code kick-before-join: true} kick categories are refused
 * before login instead (then only the allow-list and server operators are exempt).
 */
public final class LoginGuard implements Listener {

    /** Pending decisions older than this are dropped (the player never finished joining). */
    static final Duration PENDING_TTL = Duration.ofMinutes(2);
    /** Ticks between join and kick (see {@link #onJoin}). */
    static final long KICK_DELAY_TICKS = 10;
    private static final int RECENT_MAX = 200;

    /**
     * A finished decision, kept for {@code /antivpn check}.
     *
     * @param name    player name
     * @param id      player UUID
     * @param verdict what the address is
     * @param outcome what happened ({@code allowed}, {@code flagged}, {@code kicked}, ...)
     * @param time    when
     */
    public record Decision(String name, UUID id, Verdict verdict, String outcome, Instant time) {
    }

    private record Pending(Verdict verdict, Action action, String name, Instant time) {
    }

    /** What the guard needs from the module; an interface so tests can stub it. */
    public interface Host {
        /** @return current settings */
        Settings settings();

        /** @return the detector */
        Detector detector();

        /** @return module messages */
        Messages messages();

        /** @return core alerts */
        AlertService alerts();

        /** @return core suspicion bus */
        SuspicionService suspicion();

        /** @return decision log */
        DecisionLog log();

        /**
         * @param task run on the main thread next tick
         */
        void runNextTick(Runnable task);

        /**
         * @param task  run on the main thread later
         * @param ticks delay
         */
        void runLater(Runnable task, long ticks);

        /**
         * @param id a UUID
         * @return true if that player is a server operator (ops.json; usable before login)
         */
        boolean isOp(UUID id);
    }

    private final Host host;
    private final Clock clock;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Set<UUID> quietQuit = ConcurrentHashMap.newKeySet();
    private final Map<String, Instant> lastAlert = new ConcurrentHashMap<>();
    private final Map<String, Decision> recent = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Decision> eldest) {
            return size() > RECENT_MAX;
        }
    };
    private final AtomicLong checked = new AtomicLong();
    private final AtomicLong flagged = new AtomicLong();
    private final AtomicLong kicked = new AtomicLong();

    /**
     * @param host  module services
     * @param clock clock (tests)
     */
    public LoginGuard(Host host, Clock clock) {
        this.host = host;
        this.clock = clock;
    }

    /**
     * Checks the address before login. Runs on Paper's async login thread, so a slow third-party lookup only delays
     * this one player (at most {@code external.timeout-ms}).
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        InetAddress address = event.getAddress();
        if (address == null) {
            return;
        }
        Settings settings = host.settings();
        IpAddress ip = IpAddress.of(address);
        UUID id = event.getUniqueId();
        String name = event.getName();
        Verdict verdict = host.detector().check(ip, id, name, settings.external().any(), settings.external().timeout());
        checked.incrementAndGet();
        Action action = verdict.action(settings);
        if (action == Action.KICK && settings.kickBeforeJoin()) {
            if (host.isOp(id)) {
                finish(name, id, verdict, "allowed (server operator)");
                return;
            }
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, host.messages().render("antivpn.kick"));
            kicked.incrementAndGet();
            finish(name, id, verdict, "refused before join");
            if (settings.alertOnKick()) {
                alert(settings, id, name, verdict, true);
            }
            return;
        }
        if (action == Action.ALLOW) {
            String outcome;
            if (verdict.privateAddress()) {
                outcome = "allowed (private address)";
            } else if (verdict.allowedBy() != null) {
                outcome = "allowed (" + verdict.allowedBy() + " allow-list)";
            } else if (verdict.detected()) {
                outcome = "allowed (action allow)";
            } else {
                outcome = "allowed";
            }
            finish(name, id, verdict, outcome);
            return;
        }
        pending.put(id, new Pending(verdict, action, name, clock.instant()));
    }

    /**
     * Applies a pending decision once permissions are known.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Pending p = pending.remove(player.getUniqueId());
        if (p == null) {
            return;
        }
        Settings settings = host.settings();
        String bypass = settings.bypassPermission();
        if (!bypass.isEmpty() && player.hasPermission(bypass)) {
            finish(player.getName(), player.getUniqueId(), p.verdict(), "allowed (bypass permission)");
            return;
        }
        if (p.action() == Action.KICK) {
            event.joinMessage(null);
            quietQuit.add(player.getUniqueId());
            Component reason = host.messages().render("antivpn.kick");
            // Kicking in the very first tick races the client's join burst: the connection can close while the client
            // is still sending, and the client then shows "connection lost" instead of the kick text. Wait a few ticks
            // (the player is held in place and cannot chat, run commands or interact meanwhile).
            host.runLater(() -> {
                if (player.isOnline()) {
                    player.kick(reason);
                } else {
                    quietQuit.remove(player.getUniqueId());
                }
            }, KICK_DELAY_TICKS);
            kicked.incrementAndGet();
            finish(player.getName(), player.getUniqueId(), p.verdict(), "kicked");
            if (settings.alertOnKick()) {
                alert(settings, player.getUniqueId(), player.getName(), p.verdict(), true);
            }
            return;
        }
        flagged.incrementAndGet();
        finish(player.getName(), player.getUniqueId(), p.verdict(), "flagged");
        Category c = p.verdict().category();
        double weight = settings.weight(c);
        if (weight > 0) {
            host.suspicion().report(player.getUniqueId(), player.getName(), "antivpn",
                    "Joined from a " + plainCategory(c) + " address", weight);
        }
        alert(settings, player.getUniqueId(), player.getName(), p.verdict(), false);
    }

    /**
     * Hides the leave line of a player this module kicked (no public chat output).
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        pending.remove(id);
        if (quietQuit.remove(id)) {
            event.quitMessage(null);
        }
    }

    /** @param event cancelled for a player who is about to be kicked */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (quietQuit.contains(event.getPlayer().getUniqueId()) && event.hasChangedPosition()) {
            event.setCancelled(true);
        }
    }

    /** @param event cancelled for a player who is about to be kicked */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (quietQuit.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /** @param event cancelled for a player who is about to be kicked */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (quietQuit.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /** @param event cancelled for a player who is about to be kicked */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        if (quietQuit.contains(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /** Drops pending decisions of players that never finished joining. Main thread, once a minute. */
    public void purge() {
        Instant cutoff = clock.instant().minus(PENDING_TTL);
        pending.values().removeIf(p -> p.time().isBefore(cutoff));
        Instant alertCutoff = clock.instant().minus(Duration.ofHours(24));
        lastAlert.values().removeIf(t -> t.isBefore(alertCutoff));
    }

    /**
     * @param nameOrId player name (case-insensitive)
     * @return the last decision for that player since the start
     */
    public Optional<Decision> lastDecision(String nameOrId) {
        synchronized (recent) {
            return Optional.ofNullable(recent.get(nameOrId.toLowerCase(Locale.ROOT)));
        }
    }

    /** @return names with a recorded decision, newest last */
    public List<String> recentNames() {
        synchronized (recent) {
            List<String> out = new ArrayList<>();
            recent.values().forEach(d -> out.add(d.name()));
            return out;
        }
    }

    /** @return {checked, flagged, kicked} since the start */
    public long[] counters() {
        return new long[]{checked.get(), flagged.get(), kicked.get()};
    }

    /** @return number of decisions waiting for the player to finish joining */
    public int pendingCount() {
        return pending.size();
    }

    private void finish(String name, UUID id, Verdict verdict, String outcome) {
        Decision d = new Decision(name, id, verdict, outcome, clock.instant());
        synchronized (recent) {
            recent.remove(name.toLowerCase(Locale.ROOT));
            recent.put(name.toLowerCase(Locale.ROOT), d);
        }
        host.log().record(d, host.settings());
    }

    private void alert(Settings settings, UUID id, String name, Verdict verdict, boolean refused) {
        Category c = verdict.category();
        String key = id + ":" + c + ":" + refused;
        Instant now = clock.instant();
        Instant last = lastAlert.get(key);
        if (last != null && Duration.between(last, now).compareTo(settings.alertCooldown()) < 0) {
            return;
        }
        lastAlert.put(key, now);
        Messages m = host.messages();
        Map<String, String> ph = Messages.placeholders("player", name, "category", plain(m, "antivpn.category." + c.key(), Map.of()),
                "source", verdict.source() == null ? "-" : verdict.source(), "ip", verdict.ip().toString());
        Alert.Builder b = Alert.builder("antivpn", plain(m, refused ? "antivpn.alert.title-refused" : "antivpn.alert.title-flagged", ph))
                .player(id, name)
                .severity(refused ? AlertSeverity.INFO : settings.severity())
                .detail(plain(m, "antivpn.alert.network", ph));
        if (settings.showIpInAlerts()) {
            b.detail(plain(m, "antivpn.alert.address", ph));
        }
        b.action(plain(m, "antivpn.alert.button-check", ph), "/antivpn check " + name,
                plain(m, "antivpn.alert.button-check-hover", ph));
        b.action(plain(m, "antivpn.alert.button-allow", ph), "/antivpn allow " + name,
                plain(m, "antivpn.alert.button-allow-hover", ph));
        host.alerts().raise(b.build());
    }

    private static String plainCategory(Category c) {
        return switch (c) {
            case TOR -> "Tor exit";
            case VPN -> "VPN or proxy";
            case DATACENTER -> "hosting or datacenter";
        };
    }

    private static String plain(Messages m, String key, Map<String, String> ph) {
        return PlainTextComponentSerializer.plainText().serialize(m.render(key, ph));
    }

    /**
     * @param player an online player
     * @return the player's address, or empty
     */
    public static Optional<IpAddress> addressOf(Player player) {
        InetSocketAddress a = player.getAddress();
        return a == null || a.getAddress() == null ? Optional.empty() : Optional.of(IpAddress.of(a.getAddress()));
    }
}
