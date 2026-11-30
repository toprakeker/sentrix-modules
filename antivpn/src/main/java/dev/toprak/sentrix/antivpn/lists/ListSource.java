package dev.toprak.sentrix.antivpn.lists;

import dev.toprak.sentrix.antivpn.Category;

import java.time.Duration;
import java.util.List;

/**
 * One downloadable list.
 *
 * @param name     id, also the cache file name
 * @param category what a match means (ignored for {@link Format#IP2ASN}, which takes the category per ASN)
 * @param urls     one or more URLs; the cache holds all of them joined
 * @param refresh  how old the cached copy may get before it is downloaded again
 * @param enabled  false keeps the source out of every check (and stops downloads)
 * @param format   file format
 */
public record ListSource(String name, Category category, List<String> urls, Duration refresh, boolean enabled,
                         Format format) {

    /** File formats. */
    public enum Format {
        /** One address or CIDR per line, {@code #} comments. */
        PLAIN,
        /** iptoasn.com {@code ip2asn-combined.tsv.gz}: start, end, ASN, country, description (tab separated). */
        IP2ASN
    }

    /** Copies the URL list. */
    public ListSource {
        urls = List.copyOf(urls);
    }

    /** @return cache file name below the {@code lists/} folder */
    public String cacheFileName() {
        return format == Format.IP2ASN ? name + ".tsv.gz" : name + ".txt";
    }
}
