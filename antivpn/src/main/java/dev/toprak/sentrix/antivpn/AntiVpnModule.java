package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.external.ExternalChecker;
import dev.toprak.sentrix.antivpn.external.IpApiProvider;
import dev.toprak.sentrix.antivpn.external.ProxyCheckProvider;
import dev.toprak.sentrix.antivpn.lists.ListStore;
import dev.toprak.sentrix.antivpn.net.Http;
import dev.toprak.sentrix.antivpn.net.JdkHttp;
import dev.toprak.sentrix.api.alert.AlertService;
import dev.toprak.sentrix.api.message.Messages;
import dev.toprak.sentrix.api.module.ModuleContext;
import dev.toprak.sentrix.api.module.SentrixModule;
import dev.toprak.sentrix.api.suspicion.SuspicionService;
import org.bukkit.Bukkit;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

import java.io.File;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Anti-VPN module: checks every joining player's address against local lists (Tor exits, VPN and datacenter ranges,
 * optional ASNs) and, only if the owner enables them, third-party services; then allows, flags or kicks per category.
 */
public final class AntiVpnModule implements SentrixModule, LoginGuard.Host {

    /** Permission to see addresses in {@code /antivpn check}. */
    public static final String PERM_IP = "sentrix.antivpn.ip";
    /** Permission for {@code /antivpn}. */
    public static final String PERM_COMMAND = "sentrix.antivpn";

    private ModuleContext ctx;
    private volatile Settings settings;
    private volatile ExternalChecker external;
    private AllowList allowList;
    private ListStore store;
    private Detector detector;
    private DecisionLog log;
    private LoginGuard guard;
    private Http http;
    private ScheduledExecutorService background;
    private ExecutorService lookups;
    private ScheduledFuture<?> refreshTask;

    @Override
    public void onLoad(ModuleContext context) {
        this.ctx = context;
    }

    @Override
    public void onEnable() {
        background = Executors.newSingleThreadScheduledExecutor(daemon("Sentrix-antivpn-lists"));
        ThreadPoolExecutor pool = new ThreadPoolExecutor(8, 8, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                daemon("Sentrix-antivpn-lookup"));
        pool.allowCoreThreadTimeOut(true);
        lookups = pool;
        http = new JdkHttp("Sentrix-AntiVPN/" + ctx.version() + " (Minecraft server; +https://github.com/toprakeker/Sentrix)",
                64L * 1024 * 1024);
        File folder = ctx.dataFolder();
        allowList = new AllowList(new File(folder, "allowlist.yml"), ctx.logger());
        store = new ListStore(new File(folder, "lists"), http, Clock.systemUTC(), ctx.logger());
        log = new DecisionLog(ctx.logger(), new File(folder, "decisions.log"), background);
        detector = new Detector(store::entries, () -> settings.custom(), allowList, () -> external);
        guard = new LoginGuard(this, Clock.systemUTC());
        ctx.saveDefaultResource("messages.yml");
        registerPermission("sentrix.antivpn.bypass", "Never kicked or flagged by the anti-VPN module.");
        registerPermission(PERM_IP, "See player addresses in /antivpn check.");
        applySettings(false);

        ctx.registerListener(guard);
        ctx.registerCommand(new AntiVpnCommand(this));
        ctx.runTaskTimer(guard::purge, 1200L, 1200L);
        ctx.logger().info(summary());
    }

    @Override
    public void onDisable() {
        if (background != null) {
            background.shutdownNow();
        }
        if (lookups != null) {
            lookups.shutdownNow();
        }
    }

    /**
     * Re-reads config.yml, messages.yml and allowlist.yml, re-reads the saved lists and downloads the ones that are due.
     *
     * @return warnings about bad config values
     */
    public List<String> reload() {
        ctx.reloadConfig();
        Messages m = ctx.messages();
        try {
            m.getClass().getMethod("reload").invoke(m); // core YamlMessages: re-read the file from disk
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // a core without reload(): messages stay as loaded at startup
        }
        return applySettings(true);
    }

    private List<String> applySettings(boolean reload) {
        List<String> warnings = new ArrayList<>();
        Settings s = Settings.parse(ctx.config(), warnings::add);
        warnings.forEach(w -> ctx.logger().warning("config.yml: " + w));
        allowList.load(s.allowPlayers(), s.allowCidrs());
        this.settings = s;
        this.external = buildExternal(s);
        if (refreshTask != null) {
            refreshTask.cancel(false);
        }
        // Read saved copies first (players are checked against them at once), then download what is missing or old.
        background.execute(() -> {
            try {
                store.configure(s.allSources(), s.asns());
                store.refresh(false);
            } catch (RuntimeException e) {
                ctx.logger().warning("List update failed: " + e);
            }
        });
        long every = s.refreshCheck().toMinutes();
        refreshTask = background.scheduleWithFixedDelay(() -> {
            try {
                store.refresh(false);
            } catch (RuntimeException e) {
                ctx.logger().warning("List update failed: " + e);
            }
        }, every, every, TimeUnit.MINUTES);
        if (reload) {
            ctx.logger().info(summary());
        }
        return warnings;
    }

    private ExternalChecker buildExternal(Settings s) {
        List<ExternalChecker.Slot> slots = new ArrayList<>();
        Settings.External e = s.external();
        if (e.proxycheck()) {
            slots.add(new ExternalChecker.Slot(new ProxyCheckProvider(http, e.proxycheckKey(), "https://proxycheck.io/v3/"),
                    e.proxycheckPerMinute()));
        }
        if (e.ipApi()) {
            slots.add(new ExternalChecker.Slot(new IpApiProvider(http, e.ipApiKey(), "http://ip-api.com/json/",
                    "https://pro.ip-api.com/json/"), e.ipApiPerMinute()));
        }
        return new ExternalChecker(slots, e.cacheTtl(), Clock.systemUTC(), ctx.logger(), lookups);
    }

    private String summary() {
        Settings s = settings;
        StringJoiner actions = new StringJoiner(", ");
        for (Category c : Category.values()) {
            actions.add(c.key() + "=" + s.action(c).key());
        }
        StringJoiner lists = new StringJoiner(", ");
        s.allSources().stream().filter(x -> x.enabled()).forEach(x -> lists.add(x.name()));
        String ext = s.external().any() ? String.join(", ", external.names()) + " (sends player addresses to them)"
                : "off (local checks only)";
        return "Anti-VPN active: " + actions + (s.kickBeforeJoin() ? ", kicks before join" : "") + "; lists: "
                + (lists.length() == 0 ? "none" : lists) + "; third-party services: " + ext + ".";
    }

    private void registerPermission(String node, String description) {
        if (Bukkit.getPluginManager().getPermission(node) == null) {
            Bukkit.getPluginManager().addPermission(new Permission(node, description, PermissionDefault.OP));
        }
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    // --- LoginGuard.Host and command access ---

    @Override
    public Settings settings() {
        return settings;
    }

    @Override
    public Detector detector() {
        return detector;
    }

    @Override
    public Messages messages() {
        return ctx.messages();
    }

    @Override
    public AlertService alerts() {
        return ctx.sentrix().alerts();
    }

    @Override
    public SuspicionService suspicion() {
        return ctx.sentrix().suspicion();
    }

    @Override
    public DecisionLog log() {
        return log;
    }

    @Override
    public void runNextTick(Runnable task) {
        ctx.runTask(task);
    }

    @Override
    public void runLater(Runnable task, long ticks) {
        ctx.runTaskLater(task, ticks);
    }

    @Override
    public boolean isOp(UUID id) {
        return Bukkit.getOperators().stream().anyMatch(p -> id.equals(p.getUniqueId()));
    }

    /** @return the module context */
    ModuleContext context() {
        return ctx;
    }

    /** @return the login guard */
    LoginGuard guard() {
        return guard;
    }

    /** @return the list store */
    ListStore store() {
        return store;
    }

    /** @return the allow-list */
    AllowList allowList() {
        return allowList;
    }

    /** @return the current third-party checker */
    ExternalChecker external() {
        return external;
    }

    /** @return executor for lookups started by commands */
    ExecutorService lookups() {
        return lookups;
    }

    /** @return executor for list downloads */
    ScheduledExecutorService background() {
        return background;
    }
}
