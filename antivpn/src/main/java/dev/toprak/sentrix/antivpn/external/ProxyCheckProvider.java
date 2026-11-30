package dev.toprak.sentrix.antivpn.external;

import com.google.gson.JsonElement;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * proxycheck.io, API v3 ({@code https://proxycheck.io/v3/<ip>?key=...}). Uses the {@code detections} block: {@code tor}
 * -> Tor, {@code vpn} or {@code proxy} -> VPN, {@code hosting} -> datacenter. Works without a key with a small daily
 * quota; a free key raises it.
 */
public final class ProxyCheckProvider implements Provider {

    private final Http http;
    private final String key;
    private final String baseUrl;

    /**
     * @param http    downloader
     * @param key     API key, may be empty
     * @param baseUrl {@code https://proxycheck.io/v3/} (tests point it elsewhere)
     */
    public ProxyCheckProvider(Http http, String key, String baseUrl) {
        this.http = http;
        this.key = key == null ? "" : key.trim();
        this.baseUrl = baseUrl;
    }

    @Override
    public String name() {
        return "proxycheck";
    }

    @Override
    public Answer check(IpAddress ip, Duration timeout) throws IOException {
        String url = baseUrl + ip + (key.isEmpty() ? "" : "?key=" + URLEncoder.encode(key, StandardCharsets.UTF_8));
        Http.Response r = http.get(url, timeout);
        if (r.status() == 429) {
            throw new RateLimitedException("HTTP 429", Duration.ofMinutes(5));
        }
        JsonObject root;
        try {
            root = JsonParser.parseString(new String(r.body(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("HTTP " + r.status() + ", not JSON");
        }
        String status = root.has("status") ? root.get("status").getAsString().toLowerCase(Locale.ROOT) : "";
        if (status.equals("denied")) {
            throw new RateLimitedException(message(root), Duration.ofHours(1));
        }
        if (!status.equals("ok") && !status.equals("warning")) {
            throw new IOException("status " + status + ": " + message(root));
        }
        JsonObject node = null;
        if (root.has(ip.toString()) && root.get(ip.toString()).isJsonObject()) {
            node = root.getAsJsonObject(ip.toString());
        } else {
            for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                if (e.getValue().isJsonObject() && e.getValue().getAsJsonObject().has("detections")) {
                    node = e.getValue().getAsJsonObject();
                    break;
                }
            }
        }
        if (node == null || !node.has("detections") || !node.get("detections").isJsonObject()) {
            throw new IOException("answer has no detections block");
        }
        JsonObject d = node.getAsJsonObject("detections");
        Set<Category> out = EnumSet.noneOf(Category.class);
        if (flag(d, "tor")) {
            out.add(Category.TOR);
        }
        if (flag(d, "vpn") || flag(d, "proxy")) {
            out.add(Category.VPN);
        }
        if (flag(d, "hosting")) {
            out.add(Category.DATACENTER);
        }
        return new Answer(out, null);
    }

    private static boolean flag(JsonObject o, String name) {
        JsonElement e = o.get(name);
        if (e == null || !e.isJsonPrimitive()) {
            return false;
        }
        if (e.getAsJsonPrimitive().isBoolean()) {
            return e.getAsBoolean();
        }
        String s = e.getAsString().toLowerCase(Locale.ROOT);
        return s.equals("yes") || s.equals("true");
    }

    private static String message(JsonObject root) {
        return root.has("message") ? root.get("message").getAsString() : "(no message)";
    }
}
