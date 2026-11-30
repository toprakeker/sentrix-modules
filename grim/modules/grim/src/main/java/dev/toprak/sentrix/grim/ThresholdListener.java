package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.alert.AlertService;
import dev.toprak.sentrix.api.suspicion.SuspicionThresholdEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Logger;

/** Raises the Grim staff alert (and the optional automatic actions) when a Grim flag pushed a player over the threshold. */
final class ThresholdListener implements Listener {

    private final GrimSettings settings;
    private final FlagProcessor processor;
    private final GrimAlertFactory factory;
    private final AlertService alerts;
    private final Predicate<String> commandExists;
    private final Predicate<UUID> online;
    private final Consumer<String> consoleCommand;
    private final Logger log;
    private boolean warnedModcheck;
    private boolean warnedDecoy;

    ThresholdListener(GrimSettings settings, FlagProcessor processor, GrimAlertFactory factory, AlertService alerts,
                      Predicate<String> commandExists, Predicate<UUID> online, Consumer<String> consoleCommand,
                      Logger log) {
        this.settings = settings;
        this.processor = processor;
        this.factory = factory;
        this.alerts = alerts;
        this.commandExists = commandExists;
        this.online = online;
        this.consoleCommand = consoleCommand;
        this.log = log;
    }

    @EventHandler
    public void onThreshold(SuspicionThresholdEvent event) {
        // only react when Grim was the reporter that tipped the score
        if (event.getRecentFlags().isEmpty() || !FlagProcessor.SOURCE.equals(event.getRecentFlags().get(0).source())) {
            return;
        }
        String name = event.getPlayerName();
        alerts.raise(factory.build(event.getPlayerId(), name, event.getScore(), event.getThreshold(),
                event.getRecentFlags(), settings.severity()));
        if (!online.test(event.getPlayerId())) {
            return;
        }
        if (settings.autoModcheck()) {
            if (commandExists.test("modcheck")) {
                consoleCommand.accept("modcheck " + name);
            } else if (!warnedModcheck) {
                warnedModcheck = true;
                log.warning("Auto action /modcheck skipped: no such command is installed.");
            }
        }
        if (settings.autoDecoy()) {
            if (commandExists.test("decoy")) {
                consoleCommand.accept("decoy " + name);
            } else if (!warnedDecoy) {
                warnedDecoy = true;
                log.warning("Auto action /decoy skipped: no such command is installed.");
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        processor.forget(event.getPlayer().getUniqueId());
    }
}
