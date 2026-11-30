package dev.toprak.sentrix.antivpn.lists;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.IpAddress;
import dev.toprak.sentrix.antivpn.net.IpRangeSet;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;

/** Parses list files. */
public final class ListParser {

    private ListParser() {
    }

    /**
     * Result of parsing.
     *
     * @param entries loaded sets
     * @param valid   lines/rows used (or valid)
     * @param invalid lines that were neither blank, a comment, nor an address/CIDR
     */
    public record Parsed(List<ListEntry> entries, int valid, int invalid) {

        /** @return true if this looks like a real list (at least one entry and no more junk than entries) */
        public boolean plausible() {
            return valid > 0 && invalid <= valid;
        }
    }

    /**
     * One address or CIDR per line. Blank lines and lines starting with {@code #} or {@code ;} are skipped; anything after
     * the first space/tab or {@code #} on a line is ignored.
     *
     * @param label    entry label
     * @param category entry category
     * @param reader   the text
     * @return the parsed list
     * @throws IOException on read errors
     */
    public static Parsed plain(String label, Category category, Reader reader) throws IOException {
        IpRangeSet.Builder b = IpRangeSet.builder();
        int valid = 0;
        int invalid = 0;
        BufferedReader in = reader instanceof BufferedReader br ? br : new BufferedReader(reader);
        String line;
        while ((line = in.readLine()) != null) {
            String s = line.strip();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith(";") || s.startsWith("//")) {
                continue;
            }
            int cut = s.length();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '#' || c == ';' || c == ',') {
                    cut = i;
                    break;
                }
            }
            if (b.add(s.substring(0, cut))) {
                valid++;
            } else {
                invalid++;
            }
        }
        return new Parsed(List.of(new ListEntry(label, category, b.build())), valid, invalid);
    }

    /**
     * @param label    entry label
     * @param category entry category
     * @param body     UTF-8 text
     * @return the parsed list
     */
    public static Parsed plain(String label, Category category, byte[] body) {
        try {
            return plain(label, category, new InputStreamReader(new ByteArrayInputStream(body), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e); // in-memory read
        }
    }

    /**
     * Reads an iptoasn.com combined TSV (gzip) and keeps only the ranges of the given ASNs.
     *
     * @param label  label prefix ({@code AS<n>} is appended)
     * @param asns   ASN -> category; other ASNs are skipped
     * @param gz     the gzip stream
     * @return one entry per ASN that has ranges
     * @throws IOException on read or gzip errors
     */
    public static Parsed ip2asn(String label, Map<Integer, Category> asns, InputStream gz) throws IOException {
        Map<Integer, IpRangeSet.Builder> builders = new HashMap<>();
        int valid = 0;
        int invalid = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(gz, 64 * 1024),
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                int t1 = line.indexOf('\t');
                int t2 = t1 < 0 ? -1 : line.indexOf('\t', t1 + 1);
                int t3 = t2 < 0 ? -1 : line.indexOf('\t', t2 + 1);
                if (t3 < 0) {
                    if (!line.isBlank()) {
                        invalid++;
                    }
                    continue;
                }
                int asn;
                try {
                    asn = Integer.parseInt(line.substring(t2 + 1, t3));
                } catch (NumberFormatException e) {
                    invalid++;
                    continue;
                }
                valid++;
                if (!asns.containsKey(asn)) {
                    continue;
                }
                Optional<IpAddress> start = IpAddress.parse(line.substring(0, t1));
                Optional<IpAddress> end = IpAddress.parse(line.substring(t1 + 1, t2));
                if (start.isEmpty() || end.isEmpty()) {
                    invalid++;
                    continue;
                }
                builders.computeIfAbsent(asn, k -> IpRangeSet.builder()).add(start.get(), end.get());
            }
        }
        List<ListEntry> entries = new ArrayList<>();
        builders.forEach((asn, b) -> entries.add(new ListEntry(label + " AS" + asn, asns.get(asn), b.build())));
        return new Parsed(entries, valid, invalid);
    }
}
