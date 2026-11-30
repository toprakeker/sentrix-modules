package dev.toprak.sentrix.antiesp;

import dev.toprak.sentrix.api.command.ModuleCommand;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** {@code /antiesp reload|status [player]}, also reachable as {@code /sentrix antiesp ...}. */
final class AntiEspCommand implements ModuleCommand {

    private final AntiEspModule module;

    AntiEspCommand(AntiEspModule module) {
        this.module = module;
    }

    @Override
    public String name() {
        return "antiesp";
    }

    @Override
    public String description() {
        return "Anti-ESP status and reload";
    }

    @Override
    public String usage() {
        return "/sentrix antiesp <status [player]|reload>";
    }

    @Override
    public String permission() {
        return AntiEspModule.ADMIN_PERMISSION;
    }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> module.reload(sender);
            case "status" -> module.status(sender, args.length > 1 ? args[1] : null);
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("status", "reload")) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("status")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }
}
