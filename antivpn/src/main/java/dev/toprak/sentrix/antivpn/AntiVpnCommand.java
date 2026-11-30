package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.external.ExternalChecker;
import dev.toprak.sentrix.antivpn.lists.ListStore;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;
import dev.toprak.sentrix.api.command.ModuleCommand;
import dev.toprak.sentrix.api.message.Messages;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code /antivpn check <player|ip> | status | reload | refresh | allow <player|uuid|ip|cidr> | allow remove <entry> |
 * allow list}. Also reachable as {@code /sentrix antivpn ...} through the core (0.1.4+).
 */
final class AntiVpnCommand implements ModuleCommand {

    private static final List<String> SUBS = List.of("check", "status", "allow", "reload", "refresh");

    private final AntiVpnModule module;

    AntiVpnCommand(AntiVpnModule module) {
        this.module = module;
    }

    @Override
    public String name() {
        return "antivpn";
    }

    @Override
    public String description() {
        return "Anti-VPN: check a player or address, manage the allow-list, reload.";
    }

    @Override
    public String usage() {
        return "/antivpn <check|status|allow|reload|refresh>";
    }

    @Override
    public String permission() {
        return AntiVpnModule.PERM_COMMAND;
    }

    private Messages m() {
        return module.messages();
    }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "check" -> {
                if (args.length < 2) {
                    m().send(sender, "antivpn.command.check-usage");
                } else {
                    check(sender, args[1]);
                }
            }
            case "status" -> status(sender);
            case "allow" -> allow(sender, args);
            case "reload" -> {
                List<String> warnings = module.reload();
                m().send(sender, "antivpn.command.reloaded", Messages.placeholders("warnings", String.valueOf(warnings.size())));
                for (String w : warnings) {
                    m().send(sender, "antivpn.command.reload-warning", Messages.placeholders("warning", w));
                }
            }
            case "refresh" -> {
                m().send(sender, "antivpn.command.refresh-started");
                module.background().execute(() -> {
                    int ok = module.store().refresh(true);
                    int total = (int) module.settings().allSources().stream().filter(s -> s.enabled()).count();
                    module.runNextTick(() -> m().send(sender, "antivpn.command.refresh-done",
                            Messages.placeholders("ok", String.valueOf(ok), "total", String.valueOf(total))));
                });
            }
            default -> m().send(sender, "antivpn.command.help");
        }
        return true;
    }

    private void check(CommandSender sender, String target) {
        Optional<IpAddress> literal = IpAddress.parse(target);
        IpAddress ip;
        UUID id = null;
        String name = null;
        LoginGuard.Decision last = null;
        if (literal.isPresent()) {
            ip = literal.get();
        } else {
            Player online = Bukkit.getPlayerExact(target);
            last = module.guard().lastDecision(target).orElse(null);
            if (online != null) {
                ip = LoginGuard.addressOf(online).orElse(null);
                id = online.getUniqueId();
                name = online.getName();
            } else if (last != null) {
                ip = last.verdict().ip();
                id = last.id();
                name = last.name();
            } else {
                m().send(sender, "antivpn.command.check-unknown", Messages.placeholders("target", target));
                return;
            }
            if (ip == null) {
                m().send(sender, "antivpn.command.check-unknown", Messages.placeholders("target", target));
                return;
            }
        }
        boolean showIp = literal.isPresent() || sender instanceof ConsoleCommandSender || sender.hasPermission(AntiVpnModule.PERM_IP);
        final IpAddress address = ip;
        final UUID fid = id;
        final String fname = name;
        final LoginGuard.Decision flast = last;
        final String shown = name != null ? name : target;
        Settings settings = module.settings();
        if (!settings.external().any()) {
            // local lists only: a few binary searches, answer at once (also keeps the reply visible over RCON)
            report(sender, shown, module.detector().check(address, fid, fname, false, Duration.ZERO), showIp, flast, settings);
            return;
        }
        // A third-party lookup can take a moment: run it off the main thread, answer on it.
        Bukkit.getScheduler().runTaskAsynchronously(module.context().plugin(), () -> {
            Verdict v = module.detector().check(address, fid, fname, settings.external().any(), settings.external().timeout());
            module.runNextTick(() -> report(sender, shown, v, showIp, flast, settings));
        });
    }

    private void report(CommandSender sender, String target, Verdict v, boolean showIp, LoginGuard.Decision last,
                        Settings settings) {
        Messages m = m();
        Map<String, String> ph = Messages.placeholders("target", target, "ip", v.ip().toString(),
                "source", v.source() == null ? "-" : v.source(),
                "action", v.detected() ? settings.action(v.category()).key() : "allow",
                "category", v.detected() ? plain("antivpn.category." + v.category().key()) : "-",
                "allowed-by", v.allowedBy() == null ? "-" : v.allowedBy());
        m.send(sender, "antivpn.command.check-header", ph);
        if (showIp) {
            m.send(sender, "antivpn.command.check-address", ph);
        }
        if (v.privateAddress()) {
            m.send(sender, "antivpn.command.check-private", ph);
        } else if (v.detected()) {
            m.send(sender, "antivpn.command.check-detected", ph);
            if (v.allowedBy() != null) {
                m.send(sender, "antivpn.command.check-allowed", ph);
            } else {
                m.send(sender, "antivpn.command.check-action", ph);
            }
        } else if (settings.external().any()) {
            m.send(sender, v.externalAnswered() ? "antivpn.command.check-clean-services" : "antivpn.command.check-clean-no-answer", ph);
        } else {
            m.send(sender, "antivpn.command.check-clean-local", ph);
        }
        if (last != null) {
            m.send(sender, "antivpn.command.check-last", Messages.placeholders("outcome", last.outcome(),
                    "ago", ListStore.formatAge(Duration.between(last.time(), Instant.now()))));
        }
    }

    private void status(CommandSender sender) {
        Messages m = m();
        Settings s = module.settings();
        m.send(sender, "antivpn.command.status-header", Messages.placeholders(
                "tor", s.action(Category.TOR).key(), "vpn", s.action(Category.VPN).key(),
                "datacenter", s.action(Category.DATACENTER).key()));
        for (ListStore.SourceStatus st : module.store().status()) {
            if (!st.source().enabled()) {
                m.send(sender, "antivpn.command.status-list-off", Messages.placeholders("name", st.source().name()));
                continue;
            }
            m.send(sender, "antivpn.command.status-list", Messages.placeholders(
                    "name", st.source().name(),
                    "category", st.source().format() == dev.toprak.sentrix.antivpn.lists.ListSource.Format.IP2ASN
                            ? "asn" : st.source().category().key(),
                    "ranges", String.valueOf(st.ranges()),
                    "age", st.updated() == null ? "never" : ListStore.formatAge(Duration.between(st.updated(), Instant.now())) + " ago"));
            if (st.lastError() != null) {
                m.send(sender, "antivpn.command.status-list-error", Messages.placeholders("error", st.lastError()));
            }
        }
        int custom = 0;
        for (IpRangeSet r : s.custom().values()) {
            custom += r.v4Ranges() + r.v6Ranges();
        }
        m.send(sender, "antivpn.command.status-custom", Messages.placeholders("ranges", String.valueOf(custom),
                "allow", String.valueOf(module.allowList().entries().size())));
        ExternalChecker ext = module.external();
        if (ext == null || !ext.enabled()) {
            m.send(sender, "antivpn.command.status-services-off");
        } else {
            List<String> parts = new ArrayList<>();
            for (String n : ext.names()) {
                Instant until = ext.pausedUntil(n);
                parts.add(until == null ? n : n + " (paused " + ListStore.formatAge(Duration.between(Instant.now(), until)) + ")");
            }
            m.send(sender, "antivpn.command.status-services", Messages.placeholders("services", String.join(", ", parts),
                    "cached", String.valueOf(ext.cacheSize())));
        }
        long[] c = module.guard().counters();
        m.send(sender, "antivpn.command.status-counters", Messages.placeholders("checked", String.valueOf(c[0]),
                "flagged", String.valueOf(c[1]), "kicked", String.valueOf(c[2])));
    }

    private void allow(CommandSender sender, String[] args) {
        Messages m = m();
        AllowList list = module.allowList();
        if (args.length < 2) {
            m.send(sender, "antivpn.command.allow-usage");
            return;
        }
        String op = args[1].toLowerCase(Locale.ROOT);
        try {
            if (op.equals("list")) {
                List<String> entries = list.entries();
                if (entries.isEmpty()) {
                    m.send(sender, "antivpn.command.allow-empty");
                    return;
                }
                m.send(sender, "antivpn.command.allow-header", Messages.placeholders("count", String.valueOf(entries.size())));
                for (String e : entries) {
                    m.send(sender, list.inConfig(e) ? "antivpn.command.allow-entry-config" : "antivpn.command.allow-entry",
                            Messages.placeholders("entry", describe(e)));
                }
                return;
            }
            if (op.equals("remove")) {
                if (args.length < 3) {
                    m.send(sender, "antivpn.command.allow-usage");
                    return;
                }
                String token = resolve(args[2]);
                boolean removed = list.remove(token) || (!token.equals(args[2]) && list.remove(args[2]));
                if (removed) {
                    m.send(sender, "antivpn.command.allow-removed", Messages.placeholders("entry", describe(args[2])));
                } else if (list.inConfig(args[2]) || list.inConfig(token)) {
                    m.send(sender, "antivpn.command.allow-in-config", Messages.placeholders("entry", args[2]));
                } else {
                    m.send(sender, "antivpn.command.allow-not-listed", Messages.placeholders("entry", args[2]));
                }
                return;
            }
            String token = resolve(args[1]);
            if (AllowList.kind(token) == AllowList.Kind.INVALID) {
                m.send(sender, "antivpn.command.allow-invalid", Messages.placeholders("entry", args[1]));
            } else if (list.add(token)) {
                m.send(sender, "antivpn.command.allow-added", Messages.placeholders("entry", describe(token)));
            } else {
                m.send(sender, "antivpn.command.allow-already", Messages.placeholders("entry", describe(token)));
            }
        } catch (IOException e) {
            m.send(sender, "antivpn.command.allow-save-failed", Messages.placeholders("error", String.valueOf(e.getMessage())));
        }
    }

    /** A known player name becomes their UUID (names can change); anything else stays as typed. */
    private String resolve(String token) {
        if (AllowList.kind(token) != AllowList.Kind.NAME) {
            return token;
        }
        Player online = Bukkit.getPlayerExact(token);
        if (online != null) {
            return online.getUniqueId().toString();
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(token);
        return cached != null ? cached.getUniqueId().toString() : token;
    }

    private String describe(String entry) {
        if (AllowList.kind(entry) == AllowList.Kind.UUID) {
            OfflinePlayer p = Bukkit.getOfflinePlayer(UUID.fromString(entry.trim()));
            if (p.getName() != null) {
                return entry + " (" + p.getName() + ")";
            }
        }
        return entry;
    }

    private String plain(String key) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(m().render(key));
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("check")) {
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            for (String n : module.guard().recentNames()) {
                if (!out.contains(n)) {
                    out.add(n);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("allow")) {
            out.add("list");
            out.add("remove");
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        } else if (args.length == 3 && args[0].equalsIgnoreCase("allow") && args[1].equalsIgnoreCase("remove")) {
            out.addAll(module.allowList().entries());
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
