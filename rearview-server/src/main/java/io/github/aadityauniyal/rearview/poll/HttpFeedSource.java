package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedHosts;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.feed.Secret;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Fetches a feed over HTTP, with its key in the query string or a header as the feed says.
 *
 * <p>The key must never leave in an error. Messages name {@link Feed#liveUrl()}, which has no key, and any text
 * taken from a lower-level exception has the key replaced before it is used. Responses larger than the limit are
 * refused, so a misconfigured URL that serves something huge cannot exhaust memory. The host is checked before each
 * request ({@link FeedHosts}), so a feed cannot point the server at its own network.
 */
public final class HttpFeedSource implements FeedSource {

    /** Largest response accepted by default. A city's vehicle positions are far smaller. */
    public static final long DEFAULT_MAX_BYTES = 32L << 20;

    private final Feed feed;
    private final Optional<Secret> key;
    private final HttpClient client;
    private final Duration timeout;
    private final long maxBytes;
    private final FeedHosts.Check hosts;

    public HttpFeedSource(Feed feed, Optional<Secret> key, HttpClient client, Duration timeout, long maxBytes) {
        this(feed, key, client, timeout, maxBytes, FeedHosts.configured());
    }

    public HttpFeedSource(Feed feed, Optional<Secret> key, HttpClient client, Duration timeout, long maxBytes,
            FeedHosts.Check hosts) {
        this.hosts = hosts;
        this.feed = feed;
        this.key = key;
        this.client = client;
        this.timeout = timeout;
        this.maxBytes = maxBytes;
        if (feed.needsKey() && key.isEmpty()) {
            throw new IllegalArgumentException("feed " + feed.id() + " needs a key and none is set");
        }
    }

    public static HttpClient defaultClient(Duration connectTimeout) {
        return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                // A redirect could carry the key to another host, so it is reported to the admin instead.
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public byte[] fetch() throws IOException {
        try {
            hosts.check(feed.liveUrl());
        } catch (IOException e) {
            throw new FeedFetchException(where() + e.getMessage(), 0);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(feed.liveRequestUri(key))
                .timeout(timeout)
                .header("Accept", "application/x-protobuf, application/octet-stream")
                .header("User-Agent", "RearView feed poller")
                .GET();
        if (feed.keyPlacement() == KeyPlacement.HEADER) {
            request.header(feed.keyName(), key.orElseThrow().reveal());
        }
        HttpResponse<InputStream> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FeedFetchException(where() + "interrupted", 0);
        } catch (IOException | RuntimeException e) {
            throw new FeedFetchException(where() + scrub(e.getClass().getSimpleName() + ": " + e.getMessage()), 0);
        }
        try (InputStream body = response.body()) {
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String host = response.headers().firstValue("Location").map(HttpFeedSource::hostOf).orElse("?");
                throw new FeedFetchException(where() + "HTTP " + status + ", redirected to " + host
                        + "; update the feed's URL", status);
            }
            if (status != 200) {
                throw new FeedFetchException(where() + "HTTP " + status, status);
            }
            return readLimited(body);
        } catch (FeedFetchException e) {
            throw e;
        } catch (IOException e) {
            throw new FeedFetchException(where() + scrub(e.getClass().getSimpleName() + ": " + e.getMessage()), 0);
        }
    }

    private byte[] readLimited(InputStream body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = body.read(buffer)) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new FeedFetchException(where() + "response is larger than " + maxBytes + " bytes", 200);
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static String hostOf(String location) {
        try {
            String host = java.net.URI.create(location).getHost();
            return host == null ? "a relative path" : host;
        } catch (IllegalArgumentException e) {
            return "an unreadable location";
        }
    }

    private String where() {
        return "fetching " + feed.id() + " from " + feed.liveUrl() + " failed: ";
    }

    /** Replaces the key, raw or URL-encoded, wherever it appears in a message. */
    String scrub(String message) {
        if (message == null || key.isEmpty()) {
            return String.valueOf(message);
        }
        String raw = key.get().reveal();
        String encoded = java.net.URLEncoder.encode(raw, java.nio.charset.StandardCharsets.UTF_8);
        return message.replace(raw, "[redacted]").replace(encoded, "[redacted]");
    }
}
