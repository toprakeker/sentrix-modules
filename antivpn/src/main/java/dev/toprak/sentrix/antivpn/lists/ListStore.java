package dev.toprak.sentrix.antivpn.lists;

import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.Http;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Downloads the configured lists, keeps a copy of each under {@code lists/} and serves the parsed ranges. A list that
 * cannot be downloaded keeps its cached copy; without a cached copy it is simply empty. Nothing here ever throws to the
 * caller. Call from one background thread; {@link #entries()} and {@link #status()} may be read from any thread.
 */
public final class ListStore {

    /** How long to wait after a failed download before trying that list again. */
    static final Duration RETRY_AFTER_FAILURE = Duration.ofMinutes(30);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(60);

    /**
     * What staff see in {@code /antivpn status}.
     *
     * @param source    the source
     * @param ranges    merged IPv4 + IPv6 ranges in use
     * @param lines     valid lines/rows of the last parse
     * @param updated   time of the cached copy, {@code null} if none
     * @param lastError last download error, {@code null} if the last attempt worked
     */
    public record SourceStatus(ListSource source, int ranges, int lines, Instant updated, String lastError) {
    }

    private final File dir;
    private final Http http;
    private final Clock clock;
    private final Logger logger;

    private List<ListSource> sources = List.of();
    private Map<Integer, Category> asns = Map.of();
    private final Map<String, Instant> lastFailure = new HashMap<>();
    private final Map<String, String> lastError = new HashMap<>();
    private final Map<String, ListParser.Parsed> parsed = new HashMap<>();
    private volatile List<ListEntry> entries = List.of();
    private volatile List<SourceStatus> status = List.of();

    /**
     * @param dir    cache folder ({@code <module>/lists})
     * @param http   downloader
     * @param clock  clock (tests)
     * @param logger logger
     */
    public ListStore(File dir, Http http, Clock clock, Logger logger) {
        this.dir = dir;
        this.http = http;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Sets the sources and re-reads every cached copy (no downloads).
     *
     * @param sources the sources
     * @param asns    ASN -> category for {@link ListSource.Format#IP2ASN} sources
     */
    public synchronized void configure(List<ListSource> sources, Map<Integer, Category> asns) {
        this.sources = List.copyOf(sources);
        this.asns = Map.copyOf(asns);
        parsed.clear();
        for (ListSource s : this.sources) {
            if (s.enabled()) {
                parseCached(s);
            }
        }
        publish();
    }

    /**
     * Downloads every enabled list whose cached copy is missing or older than its refresh time. A list that failed is
     * retried after 30 minutes unless {@code force}.
     *
     * @param force download every enabled list now
     * @return number of lists that were downloaded successfully
     */
    public synchronized int refresh(boolean force) {
        int ok = 0;
        Instant now = clock.instant();
        for (ListSource s : sources) {
            if (!s.enabled() || (s.format() == ListSource.Format.IP2ASN && asns.isEmpty())) {
                continue;
            }
            if (!force) {
                Instant updated = cachedTime(s);
                if (updated != null && Duration.between(updated, now).compareTo(s.refresh()) < 0) {
                    continue;
                }
                Instant failed = lastFailure.get(s.name());
                if (failed != null && Duration.between(failed, now).compareTo(RETRY_AFTER_FAILURE) < 0) {
                    continue;
                }
            }
            if (download(s)) {
                ok++;
            }
        }
        publish();
        return ok;
    }

    /** @return every loaded set, in source order (tor/vpn/datacenter precedence is applied by the caller) */
    public List<ListEntry> entries() {
        return entries;
    }

    /** @return one line per configured source */
    public List<SourceStatus> status() {
        return status;
    }

    private boolean download(ListSource s) {
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        ListParser.Parsed result;
        try {
            if (s.format() == ListSource.Format.IP2ASN) {
                byte[] body = fetch(s.urls().get(0));
                result = ListParser.ip2asn(s.name(), asns, new ByteArrayInputStream(body));
                if (result.valid() == 0) {
                    throw new IOException("the file has no usable rows");
                }
                joined.write(body);
            } else {
                for (String url : s.urls()) {
                    byte[] body = fetch(url);
                    ListParser.Parsed one = ListParser.plain(s.name(), s.category(), body);
                    if (!one.plausible()) {
                        throw new IOException(url + " does not look like an address list (" + one.valid() + " entries, "
                                + one.invalid() + " other lines)");
                    }
                    joined.write(("# " + url + "\n").getBytes(StandardCharsets.UTF_8));
                    joined.write(body);
                    joined.write('\n');
                }
                result = ListParser.plain(s.name(), s.category(), joined.toByteArray());
            }
            File target = cacheFile(s);
            Files.createDirectories(dir.toPath());
            Path tmp = Files.createTempFile(dir.toPath(), s.name(), ".part");
            Files.write(tmp, joined.toByteArray());
            try {
                Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.setLastModifiedTime(target.toPath(), FileTime.from(clock.instant()));
        } catch (IOException | RuntimeException e) {
            lastFailure.put(s.name(), clock.instant());
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            lastError.put(s.name(), msg);
            Instant cached = cachedTime(s);
            if (cached != null) {
                logger.warning("Could not download list " + s.name() + " (" + msg + "): keeping the copy from "
                        + cached.truncatedTo(java.time.temporal.ChronoUnit.SECONDS) + " (" + age(cached) + " old).");
            } else {
                logger.warning("Could not download list " + s.name() + " (" + msg + ") and there is no saved copy: "
                        + "this list stays empty until a download works.");
            }
            return false;
        }
        lastFailure.remove(s.name());
        lastError.remove(s.name());
        parsed.put(s.name(), result);
        logger.info("Downloaded list " + s.name() + ": " + result.valid() + " entries" + rangesNote(result) + ".");
        return true;
    }

    private static String rangesNote(ListParser.Parsed p) {
        int ranges = 0;
        for (ListEntry e : p.entries()) {
            ranges += e.ranges().v4Ranges() + e.ranges().v6Ranges();
        }
        return ", " + ranges + " merged ranges";
    }

    private byte[] fetch(String url) throws IOException {
        Http.Response r = http.get(url, DOWNLOAD_TIMEOUT);
        if (r.status() != 200) {
            throw new IOException("HTTP " + r.status() + " from " + url);
        }
        return r.body();
    }

    private void parseCached(ListSource s) {
        File f = cacheFile(s);
        if (!f.isFile()) {
            return;
        }
        try (InputStream in = Files.newInputStream(f.toPath())) {
            ListParser.Parsed p = s.format() == ListSource.Format.IP2ASN
                    ? (asns.isEmpty() ? new ListParser.Parsed(List.of(), 0, 0) : ListParser.ip2asn(s.name(), asns, in))
                    : ListParser.plain(s.name(), s.category(), in.readAllBytes());
            parsed.put(s.name(), p);
        } catch (IOException | RuntimeException e) {
            logger.warning("Saved copy of list " + s.name() + " is unreadable (" + e.getMessage() + "): ignoring it.");
        }
    }

    private void publish() {
        List<ListEntry> all = new ArrayList<>();
        List<SourceStatus> st = new ArrayList<>();
        Map<String, ListSource> byName = new LinkedHashMap<>();
        for (ListSource s : sources) {
            byName.put(s.name(), s);
        }
        for (ListSource s : byName.values()) {
            ListParser.Parsed p = s.enabled() ? parsed.get(s.name()) : null;
            int ranges = 0;
            if (p != null) {
                for (ListEntry e : p.entries()) {
                    if (!e.ranges().isEmpty()) {
                        all.add(e);
                    }
                    ranges += e.ranges().v4Ranges() + e.ranges().v6Ranges();
                }
            }
            st.add(new SourceStatus(s, ranges, p == null ? 0 : p.valid(), cachedTime(s), lastError.get(s.name())));
        }
        entries = List.copyOf(all);
        status = List.copyOf(st);
    }

    private File cacheFile(ListSource s) {
        return new File(dir, s.cacheFileName());
    }

    private Instant cachedTime(ListSource s) {
        File f = cacheFile(s);
        if (!f.isFile()) {
            return null;
        }
        try {
            return Files.getLastModifiedTime(f.toPath()).toInstant();
        } catch (IOException e) {
            return null;
        }
    }

    private String age(Instant t) {
        return formatAge(Duration.between(t, clock.instant()));
    }

    /**
     * @param d a duration
     * @return {@code 45 min}, {@code 3 h}, {@code 2 d}
     */
    public static String formatAge(Duration d) {
        long min = Math.max(0, d.toMinutes());
        if (min < 120) {
            return min + " min";
        }
        long h = min / 60;
        return h < 48 ? h + " h" : (h / 24) + " d";
    }
}
