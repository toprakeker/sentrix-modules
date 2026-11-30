package dev.toprak.sentrix.antivpn.net;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Minimal HTTP GET, replaceable in tests. */
public interface Http {

    /**
     * Downloads a URL.
     *
     * @param url     the URL
     * @param timeout total time allowed for the request
     * @return the response (any status)
     * @throws IOException on network errors and timeouts
     */
    Response get(String url, Duration timeout) throws IOException;

    /**
     * @param status  HTTP status code
     * @param headers response headers (names as sent)
     * @param body    response body
     */
    record Response(int status, Map<String, List<String>> headers, byte[] body) {

        /**
         * @param name header name, case-insensitive
         * @return first value, or {@code null}
         */
        public String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))
                        && !e.getValue().isEmpty()) {
                    return e.getValue().get(0);
                }
            }
            return null;
        }
    }
}
