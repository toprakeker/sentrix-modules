package dev.toprak.sentrix.antiesp;

import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Parsed {@code config.yml}. Pure data, built once per (re)load and swapped atomically, so packet threads always read
 * one consistent copy.
 */
public record AntiEspSettings(
        Set<World.Environment> environments,
        Set<String> disabledWorlds,
        String bypassPermission,
        boolean deepEnabled,
        int hideBelowY,
        int revealBelowY,
        int revealRadiusChunks,
        int remaskDelayTicks,
        String maskBlock,
        int resendChunksPerTick,
        boolean entitiesEnabled,
        Set<String> entityTypes,
        boolean keepInTabList,
        int entityIntervalTicks,
        boolean blockEntitiesEnabled,
        List<String> blockEntityTypes,
        int blockEntityRevealDistance,
        int blockEntityCheckDistance,
        double blockEntityBudgetMs) {

    /** A player must climb this many blocks above {@code reveal-below-y} before the remask timer starts. */
    public static final int REMASK_MARGIN = 4;
    /** Smallest allowed gap between hide-below-y and reveal-below-y (reach + fall margin). */
    public static final int MIN_GAP = 8;

    /**
     * @param c    the config (module config.yml)
     * @param warn receives one line per fixed or ignored value
     * @return the settings
     */
    public static AntiEspSettings parse(ConfigurationSection c, Consumer<String> warn) {
        Set<World.Environment> envs = EnumSet.noneOf(World.Environment.class);
        for (String s : c.getStringList("enabled-environments")) {
            try {
                envs.add(World.Environment.valueOf(s.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                warn.accept("enabled-environments: unknown environment '" + s + "' ignored (use NORMAL, NETHER, THE_END)");
            }
        }
        Set<String> disabled = new LinkedHashSet<>();
        for (String s : c.getStringList("disabled-worlds")) {
            disabled.add(s.toLowerCase(Locale.ROOT));
        }
        String bypass = c.getString("bypass-permission", "sentrix.antiesp.bypass");

        boolean deep = c.getBoolean("deep-mask.enabled", true);
        int hide = c.getInt("deep-mask.hide-below-y", 0);
        int reveal = c.getInt("deep-mask.reveal-below-y", 20);
        if (reveal < hide + MIN_GAP) {
            warn.accept("deep-mask.reveal-below-y (" + reveal + ") must be at least hide-below-y + " + MIN_GAP
                    + ", using " + (hide + MIN_GAP));
            reveal = hide + MIN_GAP;
        }
        int radius = Math.max(0, c.getInt("deep-mask.reveal-radius-chunks", 8));
        double delay = Math.max(0, c.getDouble("deep-mask.remask-delay-seconds", 3));
        String mask = c.getString("deep-mask.mask-block", "minecraft:deepslate").toLowerCase(Locale.ROOT);
        if (!mask.contains(":")) {
            mask = "minecraft:" + mask;
        }
        int perTick = c.getInt("deep-mask.resend-chunks-per-tick", 16);
        if (perTick < 1) {
            warn.accept("deep-mask.resend-chunks-per-tick must be 1 or more, using 1");
            perTick = 1;
        }

        boolean ents = c.getBoolean("entities.enabled", true);
        Set<String> types = new LinkedHashSet<>();
        for (String s : c.getStringList("entities.types")) {
            types.add(s.trim().toUpperCase(Locale.ROOT));
        }
        boolean tab = c.getBoolean("entities.keep-in-tab-list", true);
        int interval = Math.max(1, c.getInt("entities.check-interval-ticks", 5));

        boolean be = c.getBoolean("block-entities.enabled", true);
        List<String> beTypes = c.getStringList("block-entities.types").stream()
                .map(s -> s.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "")).toList();
        int beReveal = Math.max(2, c.getInt("block-entities.reveal-distance", 10));
        int beCheck = Math.max(beReveal, c.getInt("block-entities.check-distance", 64));
        double budget = c.getDouble("block-entities.max-ms-per-tick", 1.0);
        if (budget <= 0) {
            warn.accept("block-entities.max-ms-per-tick must be above 0, using 0.2");
            budget = 0.2;
        }
        return new AntiEspSettings(Set.copyOf(envs), Set.copyOf(disabled), bypass, deep, hide, reveal, radius,
                (int) Math.round(delay * 20), mask, perTick, ents, Set.copyOf(types), tab, interval, be,
                List.copyOf(beTypes), beReveal, beCheck, budget);
    }

    /**
     * @param name lower-case block name without namespace, for example {@code chest}
     * @return whether block entities of that block are hidden ({@code *} matches any text)
     */
    public boolean hidesBlockEntity(String name) {
        for (String p : blockEntityTypes) {
            if (glob(p, name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param typeName entity type name, for example {@code PIG}
     * @return whether entities of that type are hidden below the mask
     */
    public boolean hidesEntityType(String typeName) {
        return entityTypes.contains("*") || entityTypes.contains(typeName.toUpperCase(Locale.ROOT));
    }

    static boolean glob(String pattern, String text) {
        int star = pattern.indexOf('*');
        if (star < 0) {
            return pattern.equals(text);
        }
        String head = pattern.substring(0, star);
        String tail = pattern.substring(star + 1);
        if (tail.contains("*")) {
            return text.startsWith(head) && text.contains(tail.replace("*", ""));
        }
        return text.length() >= head.length() + tail.length() && text.startsWith(head) && text.endsWith(tail);
    }

    /**
     * @param worldName   world name
     * @param environment world environment
     * @return whether the deep mask works in this world
     */
    public boolean deepMaskIn(String worldName, World.Environment environment) {
        return deepEnabled && environments.contains(environment) && !disabledWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    /**
     * @param worldName world name
     * @return whether block entities and entities are handled in this world at all
     */
    public boolean worldAllowed(String worldName) {
        return !disabledWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }
}
