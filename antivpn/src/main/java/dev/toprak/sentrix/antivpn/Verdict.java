package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.net.IpAddress;

/**
 * The result of checking one address.
 *
 * @param ip               the address
 * @param privateAddress   LAN / loopback / CGNAT: never checked or acted on
 * @param category         the matched category, {@code null} if nothing matched
 * @param source           what matched ({@code tor}, {@code x4bnet-vpn}, {@code custom}, {@code ip-api}, ...)
 * @param allowedBy        {@code "player"} or {@code "address"} if an allow-list entry covers it, else {@code null}
 * @param externalAnswered true if a third-party service answered for this address
 */
public record Verdict(IpAddress ip, boolean privateAddress, Category category, String source, String allowedBy,
                      boolean externalAnswered) {

    /** @return true if a list or service matched */
    public boolean detected() {
        return category != null;
    }

    /**
     * @param settings current settings
     * @return the action to take (always ALLOW for private, allow-listed and clean addresses)
     */
    public Action action(Settings settings) {
        if (privateAddress || allowedBy != null || category == null) {
            return Action.ALLOW;
        }
        return settings.action(category);
    }
}
