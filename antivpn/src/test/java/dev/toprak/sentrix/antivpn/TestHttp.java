package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.net.Http;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Scripted {@link Http}: URL -> response or failure. */
public final class TestHttp implements Http {

    public final Map<String, Response> responses = new HashMap<>();
    public final List<String> requested = new ArrayList<>();
    public boolean offline;

    public TestHttp put(String url, int status, String body) {
        responses.put(url, new Response(status, Map.of(), body.getBytes(StandardCharsets.UTF_8)));
        return this;
    }

    public TestHttp put(String url, int status, String body, Map<String, List<String>> headers) {
        responses.put(url, new Response(status, headers, body.getBytes(StandardCharsets.UTF_8)));
        return this;
    }

    @Override
    public synchronized Response get(String url, Duration timeout) throws IOException {
        requested.add(url);
        if (offline) {
            throw new IOException("network unreachable");
        }
        Response r = responses.get(url);
        if (r == null) {
            return new Response(404, Map.of(), "not found".getBytes(StandardCharsets.UTF_8));
        }
        return r;
    }
}
