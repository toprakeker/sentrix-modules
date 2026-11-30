package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.net.IpAddress;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Players and addresses that are never kicked or flagged: the {@code allow:} lists of config.yml plus
 * {@code allowlist.yml}, which {@code /antivpn allow} edits (so config.yml and its comments are never rewritten).
 */
public final class AllowList {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.*-]{1,32}");

    /** What kind of entry a token is. */
    public enum Kind { UUID, NAME, ADDRESS, INVALID }

    private record Snapshot(Set<UUID> ids, Set<String> names, IpRangeSet ranges) {
    }

    private final File file;
    private final Logger logger;
    private List<String> configPlayers = List.of();
    private List<String> configAddresses = List.of();
    private final List<String> filePlayers = new ArrayList<>();
    private final List<String> fileAddresses = new ArrayList<>();
    private volatile Snapshot snapshot = new Snapshot(Set.of(), Set.of(), IpRangeSet.EMPTY);

    /**
     * @param file   {@code allowlist.yml}
     * @param logger logger
     */
    public AllowList(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /**
     * @param token text
     * @return how {@link #add(String)} would store it
     */
    public static Kind kind(String token) {
        if (token == null || token.isBlank()) {
            return Kind.INVALID;
        }
        String t = token.trim();
        if (UUID_TEXT.matcher(t).matches()) {
            return Kind.UUID;
        }
        if (IpRangeSet.parseCidr(t).isPresent()) {
            return Kind.ADDRESS;
        }
        return NAME.matcher(t).matches() ? Kind.NAME : Kind.INVALID;
    }

    /**
     * Re-reads allowlist.yml and takes the config lists.
     *
     * @param players   {@code allow.players} from config.yml
     * @param addresses {@code allow.addresses} from config.yml
     */
    public synchronized void load(List<String> players, List<String> addresses) {
        configPlayers = List.copyOf(players);
        configAddresses = List.copyOf(addresses);
        filePlayers.clear();
        fileAddresses.clear();
        if (file.isFile()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            filePlayers.addAll(y.getStringList("players"));
            fileAddresses.addAll(y.getStringList("addresses"));
        }
        rebuild();
    }

    /**
     * Adds an entry to allowlist.yml.
     *
     * @param token UUID, name, address or CIDR
     * @return false if it is invalid or already listed
     * @throws IOException if the file cannot be written
     */
    public synchronized boolean add(String token) throws IOException {
        Kind k = kind(token);
        if (k == Kind.INVALID) {
            return false;
        }
        String t = token.trim();
        List<String> target = k == Kind.ADDRESS ? fileAddresses : filePlayers;
        for (String s : target) {
            if (s.equalsIgnoreCase(t)) {
                return false;
            }
        }
        target.add(t);
        save();
        rebuild();
        return true;
    }

    /**
     * Removes an entry from allowlist.yml (entries in config.yml must be removed there).
     *
     * @param token the entry
     * @return false if allowlist.yml does not contain it
     * @throws IOException if the file cannot be written
     */
    public synchronized boolean remove(String token) throws IOException {
        String t = token.trim();
        boolean removed = filePlayers.removeIf(s -> s.equalsIgnoreCase(t)) | fileAddresses.removeIf(s -> s.equalsIgnoreCase(t));
        if (removed) {
            save();
            rebuild();
        }
        return removed;
    }

    /** @return every entry (config.yml first, then allowlist.yml) */
    public synchronized List<String> entries() {
        List<String> out = new ArrayList<>(configPlayers);
        out.addAll(configAddresses);
        out.addAll(filePlayers);
        out.addAll(fileAddresses);
        return out;
    }

    /**
     * @param token an entry
     * @return true if it comes from config.yml (cannot be removed by command)
     */
    public synchronized boolean inConfig(String token) {
        return configPlayers.stream().anyMatch(s -> s.equalsIgnoreCase(token.trim()))
                || configAddresses.stream().anyMatch(s -> s.equalsIgnoreCase(token.trim()));
    }

    /**
     * @param id   player UUID, may be null
     * @param name player name, may be null
     * @return true if the player is allow-listed
     */
    public boolean allowsPlayer(UUID id, String name) {
        Snapshot s = snapshot;
        return (id != null && s.ids().contains(id)) || (name != null && s.names().contains(name.toLowerCase(Locale.ROOT)));
    }

    /**
     * @param ip an address
     * @return true if the address is allow-listed
     */
    public boolean allowsAddress(IpAddress ip) {
        return snapshot.ranges().contains(ip);
    }

    private void rebuild() {
        Set<UUID> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        IpRangeSet.Builder ranges = IpRangeSet.builder();
        List<String> players = new ArrayList<>(configPlayers);
        players.addAll(filePlayers);
        for (String p : players) {
            switch (kind(p)) {
                case UUID -> ids.add(UUID.fromString(p.trim()));
                case NAME -> names.add(p.trim().toLowerCase(Locale.ROOT));
                case ADDRESS -> ranges.add(p);
                default -> logger.warning("Allow-list entry '" + p + "' is not a name, UUID, address or CIDR; ignored.");
            }
        }
        List<String> addresses = new ArrayList<>(configAddresses);
        addresses.addAll(fileAddresses);
        for (String a : addresses) {
            if (!ranges.add(a)) {
                logger.warning("Allow-list address '" + a + "' is not an address or CIDR; ignored.");
            }
        }
        snapshot = new Snapshot(Set.copyOf(ids), Set.copyOf(names), ranges.build());
    }

    private void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "Edited by /antivpn allow. Players (names or UUIDs) and addresses (IP or CIDR) here are never kicked",
                "or flagged by the anti-VPN module. You can also edit this file and run /antivpn reload."));
        y.set("players", new ArrayList<>(filePlayers));
        y.set("addresses", new ArrayList<>(fileAddresses));
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        y.save(file);
    }
}
