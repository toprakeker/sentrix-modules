package dev.toprak.sentrix.grim;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Receiver of raw Grim flags. Public because {@link GrimBridge} may be defined by another class loader (the embedded
 * Grim's), where package-private types of this module are out of reach.
 */
@FunctionalInterface
public interface FlagSink {

    /**
     * @param id        player UUID
     * @param name      player name
     * @param check     Grim check name
     * @param violation violation level after this flag
     * @param verbose   lazily built verbose text
     * @param cancelled another listener cancelled the flag
     * @param exempt    the player holds the exempt permission
     */
    void flag(UUID id, String name, String check, double violation, Supplier<String> verbose, boolean cancelled,
              boolean exempt);
}
