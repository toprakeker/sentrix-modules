package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.alert.Alert;
import dev.toprak.sentrix.api.alert.AlertCase;
import dev.toprak.sentrix.api.alert.AlertService;
import dev.toprak.sentrix.api.suspicion.FlagRecord;
import dev.toprak.sentrix.api.suspicion.SuspicionThresholdEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThresholdListenerTest {

    private final List<Alert> alerts = new ArrayList<>();
    private final List<String> commands = new ArrayList<>();
    private final UUID id = UUID.randomUUID();

    private final AlertService alertService = new AlertService() {
        @Override public long raise(Alert alert) { alerts.add(alert); return alerts.size(); }
        @Override public Optional<AlertCase> find(long caseId) { return Optional.empty(); }
        @Override public List<AlertCase> recent(UUID playerId, int limit) { return List.of(); }
        @Override public boolean close(long caseId, String closedBy) { return false; }
    };

    private ThresholdListener listener(String yaml, Set<String> existing, boolean online) throws Exception {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.loadFromString(yaml);
        GrimSettings settings = GrimSettings.parse(cfg, w -> { });
        FlagProcessor processor = new FlagProcessor(settings, System::currentTimeMillis, (a, b, c, d, e) -> 0);
        GrimAlertFactory factory = new GrimAlertFactory((k, ph) -> k, existing::contains);
        return new ThresholdListener(settings, processor, factory, alertService, existing::contains, p -> online,
                commands::add, Logger.getAnonymousLogger());
    }

    private SuspicionThresholdEvent event(String newestSource) {
        return new SuspicionThresholdEvent(id, "Steve", 10, 10, List.of(
                new FlagRecord(newestSource, "Reach: vl=1.0", 1, Instant.EPOCH),
                new FlagRecord("grim", "Timer: vl=1.0", 1, Instant.EPOCH)));
    }

    @Test
    void grimFlagTippingTheScoreRaisesAnAlertAndNothingElseByDefault() throws Exception {
        listener("", Set.of("modcheck", "decoy"), true).onThreshold(event("grim"));
        assertEquals(1, alerts.size());
        assertEquals("grim", alerts.get(0).source());
        assertTrue(commands.isEmpty(), "auto actions are off by default");
    }

    @Test
    void thresholdCrossedByAnotherSourceIsNotOurAlert() throws Exception {
        listener("", Set.of(), true).onThreshold(event("modcheck"));
        assertTrue(alerts.isEmpty());
    }

    @Test
    void autoActionsRunOnlyWhenEnabledInstalledAndPlayerOnline() throws Exception {
        String on = "auto: {modcheck: true, decoy: true}";
        listener(on, Set.of("modcheck", "decoy"), true).onThreshold(event("grim"));
        assertEquals(List.of("modcheck Steve", "decoy Steve"), commands);

        commands.clear();
        listener(on, Set.of("modcheck"), true).onThreshold(event("grim"));
        assertEquals(List.of("modcheck Steve"), commands, "decoy is skipped when the command does not exist");

        commands.clear();
        listener(on, Set.of("modcheck", "decoy"), false).onThreshold(event("grim"));
        assertTrue(commands.isEmpty(), "offline players get no automatic action");
        assertEquals(3, alerts.size());
    }

    @Test
    void autoModcheckAloneLeavesDecoyAlone() throws Exception {
        listener("auto: {modcheck: true}", Set.of("modcheck", "decoy"), true).onThreshold(event("grim"));
        assertEquals(List.of("modcheck Steve"), commands);
    }
}
