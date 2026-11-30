package dev.toprak.sentrix.antivpn.external;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.toprak.sentrix.antivpn.Category;
import dev.toprak.sentrix.antivpn.net.Http;
import dev.toprak.sentrix.antivpn.net.IpAddress;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

/**
 * ip-api.com, fields {@code proxy} (proxy, VPN or Tor -> VPN) and {@code hosting} (-> datacenter). Without a key it uses
 * the free endpoint (plain HTTP, 45 requests per minute, non-commercial use only); with a key the HTTPS pro endpoint.
 * Reads the {@code X-Rl} / {@code X-Ttl} headers and pauses itself when the minute quota is used up.
 */
public final class IpApiProvider implements Provider {

    private static final String FIELDS = "status,message,proxy,hosting";

    private final Http http;
    private final String key;
    private final String freeUrl;
    private final String proUrl;

    /**
     * @param http    downloader
     * @param key     pro key, may be empty
     * @param freeUrl {@code http://ip-api.com/json/}
     * @param proUrl  {@code https://pro.ip-api.com/json/}
     */
    public IpApiProvider(Http http, String key, String freeUrl, String proUrl) {
        this.http = http;
        this.key = key == null ? "" : key.trim();
        this.freeUrl = freeUrl;
        this.proUrl = proUrl;
    }

    @Override
    public String name() {
        return "ip-api";
    }

    @Override
    public Answer check(IpAddress ip, Duration timeout) throws IOException {
        String url = key.isEmpty()
                ? freeUrl + ip + "?fields=" + FIELDS
                : proUrl + ip + "?fields=" + FIELDS + "&key=" + URLEncoder.encode(key, StandardCharsets.UTF_8);
        Http.Response r = http.get(url, timeout);
        Duration ttl = seconds(r.header("X-Ttl"), Duration.ofSeconds(60));
        if (r.status() == 429) {
            throw new RateLimitedException("HTTP 429", ttl);
        }
        if (r.status() == 403) {
            throw new RateLimitedException("HTTP 403 (key refused or banned)", Duration.ofHours(1));
        }
        JsonObject root;
        try {
            root = JsonParser.parseString(new String(r.body(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("HTTP " + r.status() + ", not JSON");
        }
        if (!root.has("status") || !root.get("status").getAsString().equals("success")) {
            throw new IOException("status " + (root.has("status") ? root.get("status").getAsString() : "?") + ": "
                    + (root.has("message") ? root.get("message").getAsString() : "(no message)"));
        }
        Set<Category> out = EnumSet.noneOf(Category.class);
        if (root.has("proxy") && root.get("proxy").getAsBoolean()) {
            out.add(Category.VPN);
        }
        if (root.has("hosting") && root.get("hosting").getAsBoolean()) {
            out.add(Category.DATACENTER);
        }
        String rl = r.header("X-Rl");
        Duration pause = "0".equals(rl == null ? null : rl.trim()) ? ttl : null;
        return new Answer(out, pause);
    }

    private static Duration seconds(String header, Duration fallback) {
        if (header == null) {
            return fallback;
        }
        try {
            return Duration.ofSeconds(Math.max(1, Long.parseLong(header.trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
