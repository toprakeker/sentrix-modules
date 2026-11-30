package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.external.ExternalChecker;
import dev.toprak.sentrix.antivpn.lists.ListEntry;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;
import dev.toprak.sentrix.antivpn.net.PrivateNetworks;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Decides what an address is. Order: private addresses (never checked), then the local lists by precedence
 * (Tor, VPN, datacenter; the owner's custom ranges first within each), then, only for addresses no local list matched
 * and only if the owner turned them on, the third-party services.
 */
public final class Detector {

    private final Supplier<List<ListEntry>> lists;
    private final Supplier<Map<Category, IpRangeSet>> custom;
    private final AllowList allowList;
    private final Supplier<ExternalChecker> external;

    /**
     * @param lists     downloaded lists
     * @param custom    owner ranges per category
     * @param allowList allow-list
     * @param external  third-party checker (may supply {@code null})
     */
    public Detector(Supplier<List<ListEntry>> lists, Supplier<Map<Category, IpRangeSet>> custom, AllowList allowList,
                    Supplier<ExternalChecker> external) {
        this.lists = lists;
        this.custom = custom;
        this.allowList = allowList;
        this.external = external;
    }

    /**
     * Checks an address. May block up to {@code timeout} when a service is asked: call it off the main thread.
     *
     * @param ip          the address
     * @param id          player UUID (allow-list), may be null
     * @param name        player name (allow-list), may be null
     * @param useExternal false to use local data only
     * @param timeout     time allowed for the services
     * @return the verdict
     */
    public Verdict check(IpAddress ip, UUID id, String name, boolean useExternal, Duration timeout) {
        if (PrivateNetworks.contains(ip)) {
            return new Verdict(ip, true, null, null, null, false);
        }
        String allowedBy = allowList.allowsPlayer(id, name) ? "player" : allowList.allowsAddress(ip) ? "address" : null;
        Map<Category, IpRangeSet> own = custom.get();
        List<ListEntry> loaded = lists.get();
        for (Category c : Category.values()) {
            IpRangeSet mine = own.get(c);
            if (mine != null && mine.contains(ip)) {
                return new Verdict(ip, false, c, "custom", allowedBy, false);
            }
            for (ListEntry e : loaded) {
                if (e.category() == c && e.ranges().contains(ip)) {
                    return new Verdict(ip, false, c, e.label(), allowedBy, false);
                }
            }
        }
        ExternalChecker ext = external.get();
        if (useExternal && allowedBy == null && ext != null && ext.enabled()) {
            ExternalChecker.Result r = ext.check(ip, timeout);
            for (Category c : Category.values()) {
                if (r.categories().contains(c)) {
                    return new Verdict(ip, false, c, String.join("+", r.answeredBy()), null, true);
                }
            }
            return new Verdict(ip, false, null, null, null, r.answered());
        }
        return new Verdict(ip, false, null, null, allowedBy, false);
    }
}
