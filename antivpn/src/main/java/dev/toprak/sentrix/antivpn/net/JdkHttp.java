package dev.toprak.sentrix.antivpn.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** {@link Http} on top of the JDK client. Follows redirects, caps bodies at {@code maxBytes}. */
public final class JdkHttp implements Http {

    private final HttpClient client;
    private final String userAgent;
    private final long maxBytes;

    /**
     * @param userAgent User-Agent header
     * @param maxBytes  larger bodies fail with an IOException
     */
    public JdkHttp(String userAgent, long maxBytes) {
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.userAgent = userAgent;
        this.maxBytes = maxBytes;
    }

    @Override
    public Response get(String url, Duration timeout) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", userAgent)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> r = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] body;
            try (InputStream in = r.body()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) {
                        throw new IOException("response larger than " + maxBytes + " bytes");
                    }
                    out.write(buf, 0, n);
                }
                body = out.toByteArray();
            }
            return new Response(r.statusCode(), r.headers().map(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } catch (IllegalArgumentException e) {
            throw new IOException("bad URL " + url, e);
        }
    }
}
