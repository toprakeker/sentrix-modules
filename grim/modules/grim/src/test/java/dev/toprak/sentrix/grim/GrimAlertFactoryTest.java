package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.alert.Alert;
import dev.toprak.sentrix.api.alert.AlertAction;
import dev.toprak.sentrix.api.alert.AlertSeverity;
import dev.toprak.sentrix.api.suspicion.FlagRecord;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrimAlertFactoryTest {

    private static FlagRecord flag(String source, String reason) {
        return new FlagRecord(source, reason, 1.0, Instant.EPOCH);
    }

    private static final List<FlagRecord> FLAGS = List.of(flag("grim", "Reach: vl=2.0"), flag("modcheck", "client mod: Wurst"),
            flag("grim", "Reach: vl=1.0 dist=3.5"), flag("grim", "Timer: vl=4.0"));

    private static GrimAlertFactory factory(Set<String> commands) {
        return new GrimAlertFactory((key, ph) -> key + ph, commands::contains);
    }

    @Test
    void summaryCountsOnlyGrimFlags() {
        assertEquals("Reach x2, Timer x1", GrimAlertFactory.summary(FLAGS));
        assertEquals("", GrimAlertFactory.summary(List.of(flag("modcheck", "x"))));
    }

    @Test
    void alertHasAllFourButtonsWhenTheCommandsExist() {
        UUID id = UUID.randomUUID();
        Alert a = factory(Set.of("spectate", "modcheck")).build(id, "Steve", 10.5, 10, FLAGS, AlertSeverity.CRITICAL);
        assertEquals("grim", a.source());
        assertEquals(id, a.playerId());
        assertEquals("Steve", a.playerName());
        assertEquals(AlertSeverity.CRITICAL, a.severity());
        assertEquals(List.of("/spectate Steve", "/freeze Steve", "/modcheck Steve", "/invsee Steve"),
                a.actions().stream().map(AlertAction::command).toList());
        assertTrue(a.details().get(0).contains("10.5"));
        assertTrue(a.details().get(0).contains("10.0"));
        assertTrue(a.details().get(1).contains("Reach x2, Timer x1"));
    }

    @Test
    void buttonsForMissingCommandsAreLeftOut() {
        Alert a = factory(Set.of()).build(UUID.randomUUID(), "Steve", 11, 10, FLAGS, AlertSeverity.WARNING);
        assertEquals(List.of("/freeze Steve", "/invsee Steve"), a.actions().stream().map(AlertAction::command).toList());
    }
}
