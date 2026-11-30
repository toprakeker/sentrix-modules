package dev.toprak.sentrix.antivpn.lists;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;

/**
 * A loaded set of ranges with what a match means.
 *
 * @param label    shown to staff ({@code tor}, {@code x4bnet-vpn}, {@code custom}, {@code AS16509})
 * @param category the category of a match
 * @param ranges   the ranges
 */
public record ListEntry(String label, Category category, IpRangeSet ranges) {
}
