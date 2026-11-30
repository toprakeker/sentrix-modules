package dev.toprak.sentrix.antiesp;

import dev.toprak.sentrix.api.message.Messages;
import dev.toprak.sentrix.api.module.ModuleContext;
import dev.toprak.sentrix.api.module.SentrixModule;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Anti-ESP / anti-freecam. Hides from every player what they could not see from where they really are: the deep
 * layer for players on the surface (mask block in chunk packets, plus entities down there), and containers that are
 * out of sight. Needs the packetevents plugin; without it the module logs one line and does nothing.
 */
public final class AntiEspModule implements SentrixModule {

    static final String PACKETEVENTS = "packetevents";
    static final String ADMIN_PERMISSION = "sentrix.antiesp.admin";

    private ModuleContext ctx;
    private AntiEspRuntime runtime;
    private String inactiveReason = "starting";
    private final List<Permission> addedPermissions = new ArrayList<>();

    @Override
    public void onLoad(ModuleContext context) {
        this.ctx = context;
    }

    @Override
    public void onEnable() {
        ctx.saveDefaultResource("config.yml");
        ctx.saveDefaultResource("messages.yml");
        ctx.reloadConfig();
        AntiEspSettings settings = AntiEspSettings.parse(ctx.config(), line -> ctx.logger().warning(line));
        addPermission(settings.bypassPermission(), "See everything anti-ESP would hide (staff).");
        addPermission(ADMIN_PERMISSION, "Use /sentrix antiesp reload|status.");
        ctx.registerCommand(new AntiEspCommand(this));

        Plugin pe = ctx.plugin().getServer().getPluginManager().getPlugin(PACKETEVENTS);
        if (pe == null) {
            inactiveReason = "packetevents-missing";
            ctx.logger().info("PacketEvents is not installed: anti-ESP stays off (install the packetevents plugin, "
                    + "2.14.0 or newer).");
            return;
        }
        // Start one tick later: every plugin is enabled by then, whatever the load order.
        ctx.runTask(() -> attach(pe, settings));
    }

    private void addPermission(String name, String description) {
        PluginManager pm = ctx.plugin().getServer().getPluginManager();
        if (name != null && !name.isBlank() && pm.getPermission(name) == null) {
            Permission p = new Permission(name, description, PermissionDefault.OP);
            pm.addPermission(p);
            addedPermissions.add(p);
        }
    }

    private void attach(Plugin pe, AntiEspSettings settings) {
        if (!pe.isEnabled()) {
            inactiveReason = "packetevents-disabled";
            ctx.logger().info("PacketEvents is installed but not enabled: anti-ESP stays off.");
            return;
        }
        try {
            AntiEspRuntime r = new AntiEspRuntime(ctx, settings);
            r.start();
            runtime = r;
            inactiveReason = null;
        } catch (Throwable t) {
            inactiveReason = "packetevents-unusable";
            ctx.logger().log(java.util.logging.Level.WARNING,
                    "PacketEvents is installed but could not be used (" + t + "): anti-ESP stays off.", t);
        }
    }

    @Override
    public void onDisable() {
        if (runtime != null) {
            try {
                runtime.stop();
            } catch (RuntimeException e) {
                ctx.logger().warning("anti-ESP shutdown: " + e);
            }
            runtime = null;
        }
        PluginManager pm = Bukkit.getPluginManager();
        for (Permission p : addedPermissions) {
            pm.removePermission(p);
        }
        addedPermissions.clear();
    }

    void reload(CommandSender sender) {
        ctx.reloadConfig();
        List<String> warnings = new ArrayList<>();
        AntiEspSettings next = AntiEspSettings.parse(ctx.config(), warnings::add);
        warnings.forEach(w -> ctx.logger().warning(w));
        if (runtime != null) {
            runtime.apply(next);
        }
        ctx.messages().send(sender, "antiesp.reloaded",
                Messages.placeholders("warnings", String.valueOf(warnings.size())));
    }

    void status(CommandSender sender, String playerName) {
        Messages m = ctx.messages();
        if (runtime == null) {
            m.send(sender, "antiesp.status.inactive",
                    Messages.placeholders("reason", m.raw("antiesp.reason." + inactiveReason) == null
                            ? inactiveReason : m.raw("antiesp.reason." + inactiveReason)));
            return;
        }
        if (playerName != null) {
            Player p = Bukkit.getPlayerExact(playerName);
            AntiEspRuntime.PlayerStatus ps = p == null ? null : runtime.status(p);
            if (ps == null) {
                m.send(sender, "antiesp.status.player-unknown", Messages.placeholders("player", playerName));
                return;
            }
            String state = m.raw("antiesp.state." + ps.stateKey());
            m.send(sender, "antiesp.status.player", Messages.placeholders(
                    "player", p.getName(), "state", state == null ? ps.state() : state, "y", String.valueOf(ps.y()),
                    "masked", String.valueOf(ps.maskedChunks()), "chunks", String.valueOf(ps.chunks()),
                    "entities", String.valueOf(ps.entitiesHidden()), "blocks", String.valueOf(ps.blocksHidden())));
            return;
        }
        AntiEspRuntime.Status st = runtime.status();
        AntiEspSettings s = st.settings();
        m.send(sender, "antiesp.status.header");
        m.send(sender, s.deepEnabled() ? "antiesp.status.deep" : "antiesp.status.deep-off", Messages.placeholders(
                "hide", String.valueOf(s.hideBelowY()), "reveal", String.valueOf(s.revealBelowY()),
                "block", s.maskBlock().replace("minecraft:", ""), "worlds", st.worlds().isEmpty() ? "-" : st.worlds()));
        m.send(sender, "antiesp.status.players", Messages.placeholders("surface", String.valueOf(st.surface()),
                "underground", String.valueOf(st.underground()), "bypass", String.valueOf(st.bypass())));
        m.send(sender, "antiesp.status.chunks", Messages.placeholders("masked", String.valueOf(st.chunksMasked()),
                "real", String.valueOf(st.chunksReal()), "resent", String.valueOf(st.resends()),
                "skipped", String.valueOf(st.resendsSkipped()), "queued", String.valueOf(st.queued()),
                "dropped", String.valueOf(st.dropped())));
        m.send(sender, "antiesp.status.hidden", Messages.placeholders("entities", String.valueOf(st.entitiesHidden()),
                "blocks", String.valueOf(st.blocksHidden()), "revealed", String.valueOf(st.blocksRevealed()),
                "raycasts", String.valueOf(st.raycasts())));
        m.send(sender, "antiesp.status.cost", Messages.placeholders(
                "chunk", String.format(Locale.ROOT, "%.0f", st.maskMicros()),
                "main", String.format(Locale.ROOT, "%.3f", st.mainMs()),
                "peak", String.format(Locale.ROOT, "%.1f", st.peakMs()),
                "resend", String.format(Locale.ROOT, "%.0f", st.resendMicros()), "errors", String.valueOf(st.errors())));
    }
}
