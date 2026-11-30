package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.lists.ListEntry;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;
import dev.toprak.sentrix.api.alert.Alert;
import dev.toprak.sentrix.api.alert.AlertService;
import dev.toprak.sentrix.api.message.Messages;
import dev.toprak.sentrix.api.suspicion.SuspicionService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The login flow with real Bukkit events (MockBukkit). */
class LoginGuardTest {

    @TempDir
    File dir;
    private ServerMock server;
    private Plugin plugin;
    private Settings settings;
    private final List<Alert> alerts = new CopyOnWriteArrayList<>();
    private final List<String> reports = new CopyOnWriteArrayList<>();
    private final List<Runnable> nextTick = new ArrayList<>();
    private final List<String> logLines = new CopyOnWriteArrayList<>();
    private final Set<UUID> ops = new java.util.HashSet<>();
    private LoginGuard guard;
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin("Sentrix");
        useConfig(c -> { });
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void useConfig(java.util.function.Consumer<YamlConfiguration> edit) throws Exception {
        YamlConfiguration cfg = BundledResourcesTest.load("config.yml");
        cfg.set("lists.custom.vpn", List.of("127.0.0.1")); // ignored: private addresses always win
        edit.accept(cfg);
        settings = Settings.parse(cfg, w -> { throw new AssertionError(w); });
        IpRangeSet.Builder tor = IpRangeSet.builder();
        tor.add("185.220.101.0/24");
        IpRangeSet.Builder vpn = IpRangeSet.builder();
        vpn.add("203.0.113.0/24");
        vpn.add("2001:db8::/32");
        List<ListEntry> lists = List.of(new ListEntry("tor", Category.TOR, tor.build()),
                new ListEntry("x4bnet-vpn", Category.VPN, vpn.build()));
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord r) { logLines.add(r.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        AllowList allow = new AllowList(new File(dir, "allowlist.yml"), logger);
        allow.load(settings.allowPlayers(), settings.allowCidrs());
        Detector detector = new Detector(() -> lists, settings::custom, allow, () -> null);
        DecisionLog log = new DecisionLog(logger, new File(dir, "decisions.log"), Runnable::run);
        Messages messages = new Messages() {
            @Override public Component render(String key, Map<String, String> placeholders) {
                return Component.text(key + placeholders.getOrDefault("player", ""));
            }
            @Override public String raw(String key) {
                return key;
            }
        };
        AlertService alertService = (AlertService) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{AlertService.class}, (p, m, a) -> {
                    if (m.getName().equals("raise")) {
                        alerts.add((Alert) a[0]);
                        return 1L;
                    }
                    return null;
                });
        SuspicionService suspicion = (SuspicionService) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SuspicionService.class}, (p, m, a) -> {
                    if (m.getName().equals("report")) {
                        reports.add(a[1] + ":" + a[2] + ":" + a[4]);
                        return 0.0;
                    }
                    return m.getReturnType() == double.class ? 0.0 : null;
                });
        guard = new LoginGuard(new LoginGuard.Host() {
            @Override public Settings settings() { return settings; }
            @Override public Detector detector() { return detector; }
            @Override public Messages messages() { return messages; }
            @Override public AlertService alerts() { return alertService; }
            @Override public SuspicionService suspicion() { return suspicion; }
            @Override public DecisionLog log() { return log; }
            @Override public void runNextTick(Runnable task) { nextTick.add(task); }
            @Override public void runLater(Runnable task, long ticks) { nextTick.add(task); }
            @Override public boolean isOp(UUID id) { return ops.contains(id); }
        }, clock);
        server.getPluginManager().registerEvents(guard, plugin);
    }

    @SuppressWarnings("deprecation")
    private AsyncPlayerPreLoginEvent preLogin(PlayerMock p, String address) throws Exception {
        AsyncPlayerPreLoginEvent e = new AsyncPlayerPreLoginEvent(p.getName(), InetAddress.getByName(address), p.getUniqueId());
        guard.onPreLogin(e);
        return e;
    }

    private PlayerMock join(PlayerMock p) {
        PlayerJoinEvent e = new PlayerJoinEvent(p, Component.text(p.getName() + " joined the game"));
        guard.onJoin(e);
        lastJoinMessage = e.joinMessage();
        return p;
    }

    private Component lastJoinMessage;

    private void tick() {
        List<Runnable> run = new ArrayList<>(nextTick);
        nextTick.clear();
        run.forEach(Runnable::run);
    }

    @Test
    void vpnPlayerIsFlaggedOnceWithSuspicionAndAlert() throws Exception {
        PlayerMock p = server.addPlayer("Steve");
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, preLogin(p, "203.0.113.9").getLoginResult());
        join(p);
        tick();
        assertTrue(p.isOnline());
        assertEquals(1, alerts.size());
        Alert a = alerts.get(0);
        assertEquals("antivpn", a.source());
        assertEquals(p.getUniqueId(), a.playerId());
        assertTrue(a.details().stream().noneMatch(d -> d.contains("203.0.113.9")), "no address unless show-ip-in-alerts");
        assertTrue(a.actions().stream().anyMatch(x -> x.command().equals("/antivpn check Steve")));
        assertEquals(List.of("Steve:antivpn:2.0"), reports);
        assertTrue(logLines.stream().anyMatch(l -> l.equals("Steve 203.0.113.9: vpn (x4bnet-vpn) -> flagged")), logLines.toString());
        assertTrue(new File(dir, "decisions.log").isFile());

        // rejoin within the cooldown: flagged again in the log, no second alert
        preLogin(p, "203.0.113.9");
        join(p);
        assertEquals(1, alerts.size());
        assertEquals(2, reports.size());
        clock.advance(Duration.ofMinutes(61));
        preLogin(p, "203.0.113.9");
        join(p);
        assertEquals(2, alerts.size());
    }

    @Test
    void torPlayerIsKickedNextTickWithoutJoinOrQuitLine() throws Exception {
        PlayerMock p = server.addPlayer("Alex");
        preLogin(p, "185.220.101.7");
        join(p);
        assertNull(lastJoinMessage, "no public join line for a refused player");
        assertTrue(p.isOnline());
        PlayerMoveEvent move = new PlayerMoveEvent(p, p.getLocation(), p.getLocation().clone().add(1, 0, 0));
        guard.onMove(move);
        assertTrue(move.isCancelled(), "held in place until the kick");
        PlayerCommandPreprocessEvent cmd = new PlayerCommandPreprocessEvent(p, "/spawn");
        guard.onCommand(cmd);
        assertTrue(cmd.isCancelled());
        List<Component> quitLines = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void quit(PlayerQuitEvent q) {
                quitLines.add(q.quitMessage());
            }
        }, plugin);
        tick();
        assertFalse(p.isOnline(), "kicked on the next tick");
        if (quitLines.isEmpty()) { // the mock server did not fire a quit event for the kick: fire one like Paper does
            PlayerQuitEvent quit = new PlayerQuitEvent(p, Component.text("Alex left the game"), PlayerQuitEvent.QuitReason.KICKED);
            guard.onQuit(quit);
            quitLines.add(quit.quitMessage());
        }
        assertNull(quitLines.get(quitLines.size() - 1), "no public leave line for a refused player");
        assertEquals(1, alerts.size());
        assertTrue(PlainTextComponentSerializer.plainText().serialize(Component.text(alerts.get(0).title()))
                .contains("title-refused"));
        assertTrue(reports.isEmpty(), "refused players get no suspicion points");
        assertEquals("kicked", guard.lastDecision("alex").orElseThrow().outcome());
    }

    @Test
    void bypassPermissionSkipsTheAction() throws Exception {
        PlayerMock p = server.addPlayer("Staff");
        p.addAttachment(plugin, "sentrix.antivpn.bypass", true);
        preLogin(p, "185.220.101.7");
        join(p);
        tick();
        assertTrue(p.isOnline());
        assertTrue(alerts.isEmpty());
        assertEquals("allowed (bypass permission)", guard.lastDecision("Staff").orElseThrow().outcome());
    }

    @Test
    void privateAddressesAreNeverActedOnEvenIfListed() throws Exception {
        PlayerMock p = server.addPlayer("Lan");
        for (String a : new String[]{"127.0.0.1", "192.168.1.8", "100.64.1.1", "10.0.0.2", "::1"}) {
            AsyncPlayerPreLoginEvent e = preLogin(p, a);
            assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, e.getLoginResult());
            join(p);
            tick();
            assertTrue(p.isOnline(), a);
        }
        assertTrue(alerts.isEmpty());
        assertEquals("allowed (private address)", guard.lastDecision("lan").orElseThrow().outcome());
    }

    @Test
    void allowListedPlayerIsLetIn() throws Exception {
        useConfig(c -> c.set("allow.players", List.of("Friend")));
        PlayerMock p = server.addPlayer("Friend");
        preLogin(p, "185.220.101.7");
        join(p);
        tick();
        assertTrue(p.isOnline());
        assertTrue(alerts.isEmpty());
        assertEquals("allowed (player allow-list)", guard.lastDecision("friend").orElseThrow().outcome());
    }

    @Test
    void kickBeforeJoinRefusesAtPreLoginButLetsOpsIn() throws Exception {
        useConfig(c -> c.set("kick-before-join", true));
        PlayerMock p = server.addPlayer("Evader");
        AsyncPlayerPreLoginEvent e = preLogin(p, "185.220.101.7");
        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, e.getLoginResult());
        assertEquals("antivpn.kick", PlainTextComponentSerializer.plainText().serialize(e.kickMessage()));
        assertEquals("refused before join", guard.lastDecision("evader").orElseThrow().outcome());

        PlayerMock op = server.addPlayer("Owner");
        ops.add(op.getUniqueId());
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, preLogin(op, "185.220.101.7").getLoginResult());
    }

    @Test
    void ipv6AndActionAllow() throws Exception {
        useConfig(c -> c.set("actions.vpn", "allow"));
        PlayerMock p = server.addPlayer("Six");
        preLogin(p, "2001:db8::42");
        join(p);
        tick();
        assertTrue(p.isOnline());
        assertTrue(alerts.isEmpty());
        assertEquals("allowed (action allow)", guard.lastDecision("six").orElseThrow().outcome());
        assertTrue(logLines.stream().anyMatch(l -> l.startsWith("Six 2001:db8::42: vpn")), logLines.toString());
    }

    @Test
    void cleanJoinsAreNotLoggedByDefaultAndPendingExpires() throws Exception {
        PlayerMock p = server.addPlayer("Clean");
        PlayerMock q = server.addPlayer("Ghost");
        long before = guard.counters()[0]; // the mock server runs its own pre-login for addPlayer
        preLogin(p, "8.8.8.8");
        join(p);
        assertTrue(logLines.isEmpty(), logLines.toString());
        preLogin(q, "203.0.113.1");
        assertEquals(1, guard.pendingCount());
        clock.advance(Duration.ofMinutes(3));
        guard.purge();
        assertEquals(0, guard.pendingCount());
        assertEquals(before + 2, guard.counters()[0]);
    }
}
