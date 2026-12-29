package io.github.aadityauniyal.rearview.gtfs;

import io.github.aadityauniyal.rearview.feed.FeedHosts;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Keeps a feed's static GTFS current. Publishers replace their zip when timetables change, often without notice,
 * so the loader fetches it again from time to time and swaps the new version in only when it really changed.
 *
 * <p>A refresh asks the server whether the zip changed since the last fetch ({@code If-None-Match} and
 * {@code If-Modified-Since}); many servers ignore that, so a zip whose bytes hash the same as the loaded one is
 * also treated as unchanged and not parsed again. A new zip that cannot be read, or that has no trips, is refused
 * and the version already loaded stays in use: a bad upload by the publisher must not blank a city's reliability
 * pages.
 */
public final class StaticGtfsLoader {

    /** Largest zip accepted by default. A large city's static GTFS is tens of megabytes. */
    public static final long DEFAULT_MAX_BYTES = 256L << 20;

    /** One attempt to fetch the zip, given what the last successful fetch returned. */
    public interface Fetcher {
        Response fetch(Optional<String> etag, Optional<String> lastModified) throws IOException;
    }

    /**
     * What the server answered. {@code body} is empty for 304 Not Modified.
     */
    public record Response(int status, byte[] body, Optional<String> etag, Optional<String> lastModified) {
    }

    public enum Outcome {
        /** The first version was loaded. */
        LOADED,
        /** A changed version replaced the loaded one. */
        UPDATED,
        /** The publisher's zip has not changed. */
        UNCHANGED,
        /** The fetch or the new zip failed; any version already loaded stays. */
        FAILED
    }

    public record Refresh(Outcome outcome, String message) {
    }

    private record Loaded(StaticGtfs gtfs, byte[] sha256, Instant loadedAt, Optional<String> etag,
            Optional<String> lastModified) {
    }

    private final Fetcher fetcher;
    private final GtfsReader reader;
    private final Clock clock;
    private volatile Loaded loaded;

    public StaticGtfsLoader(Fetcher fetcher, GtfsReader reader, Clock clock) {
        this.fetcher = fetcher;
        this.reader = reader;
        this.clock = clock;
    }

    /** The version in use, if one has loaded. */
    public Optional<StaticGtfs> current() {
        Loaded now = loaded;
        return now == null ? Optional.empty() : Optional.of(now.gtfs());
    }

    /** When the version in use was loaded. */
    public Optional<Instant> loadedAt() {
        Loaded now = loaded;
        return now == null ? Optional.empty() : Optional.of(now.loadedAt());
    }

    /** Fetches the zip and loads it if it changed. Refreshes take turns; reads of {@link #current()} never wait. */
    public synchronized Refresh refresh() {
        Loaded before = loaded;
        Response response;
        try {
            response = before == null ? fetcher.fetch(Optional.empty(), Optional.empty())
                    : fetcher.fetch(before.etag(), before.lastModified());
        } catch (IOException e) {
            return new Refresh(Outcome.FAILED, "fetching the static GTFS failed: " + e.getMessage());
        }
        if (response.status() == 304 && before != null) {
            return new Refresh(Outcome.UNCHANGED, "the publisher reports no change");
        }
        if (response.status() != 200) {
            return new Refresh(Outcome.FAILED, "fetching the static GTFS failed: HTTP " + response.status());
        }
        byte[] hash = sha256(response.body());
        if (before != null && Arrays.equals(hash, before.sha256())) {
            loaded = new Loaded(before.gtfs(), hash, before.loadedAt(), response.etag(), response.lastModified());
            return new Refresh(Outcome.UNCHANGED, "the zip is byte for byte the same");
        }
        StaticGtfs gtfs;
        try {
            gtfs = reader.read(new ByteArrayInputStream(response.body()));
        } catch (IOException e) {
            return new Refresh(Outcome.FAILED, "the new static GTFS cannot be read, so the previous one stays: "
                    + e.getMessage());
        }
        if (gtfs.trips().isEmpty()) {
            return new Refresh(Outcome.FAILED, "the new static GTFS has no trips, so the previous one stays");
        }
        loaded = new Loaded(gtfs, hash, clock.instant(), response.etag(), response.lastModified());
        return new Refresh(before == null ? Outcome.LOADED : Outcome.UPDATED, gtfs.trips().size() + " trips, "
                + gtfs.stops().size() + " stops, " + gtfs.problems().values().stream().mapToInt(i -> i).sum()
                + " problems");
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every JDK has SHA-256", e);
        }
    }

    /** Redirects a timetable fetch follows at most. */
    public static final int MAX_REDIRECTS = 5;

    /** {@link #http(URI, HttpClient, Duration, long, FeedHosts.Check)} with the server's host check. */
    public static Fetcher http(URI url, HttpClient client, Duration timeout, long maxBytes) {
        return http(url, client, timeout, maxBytes, FeedHosts.configured());
    }

    /**
     * Fetches over HTTP with conditional headers. No key is sent: static GTFS is published openly by the
     * publishers RearView has met so far. Because no key is sent, redirects to other hosts, such as a download
     * mirror, are followed, up to {@link #MAX_REDIRECTS} and never from HTTPS to plain HTTP. They are followed here
     * rather than by the client, so every host, the first and each one redirected to, passes {@code hosts} before
     * a request is sent to it.
     */
    public static Fetcher http(URI url, HttpClient client, Duration timeout, long maxBytes, FeedHosts.Check hosts) {
        return (etag, lastModified) -> {
            URI at = url;
            for (int redirects = 0; ; redirects++) {
                hosts.check(at);
                HttpRequest.Builder request = HttpRequest.newBuilder(at).timeout(timeout)
                        .header("User-Agent", "RearView static GTFS loader").GET();
                etag.ifPresent(value -> request.header("If-None-Match", value));
                lastModified.ifPresent(value -> request.header("If-Modified-Since", value));
                HttpResponse<InputStream> response;
                try {
                    response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                }
                try (InputStream body = response.body()) {
                    int status = response.statusCode();
                    if (isRedirect(status)) {
                        if (redirects == MAX_REDIRECTS) {
                            throw new IOException("more than " + MAX_REDIRECTS + " redirects");
                        }
                        at = redirectTarget(at, response.headers().firstValue("Location"));
                        continue;
                    }
                    byte[] bytes = status == 200 ? readLimited(body, maxBytes) : new byte[0];
                    return new Response(status, bytes, response.headers().firstValue("ETag"),
                            response.headers().firstValue("Last-Modified"));
                }
            }
        };
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static URI redirectTarget(URI from, Optional<String> location) throws IOException {
        URI to;
        try {
            to = from.resolve(location.orElseThrow(() -> new IOException("a redirect with no Location")));
        } catch (IllegalArgumentException e) {
            throw new IOException("a redirect to an unreadable location");
        }
        String scheme = to.getScheme() == null ? "" : to.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(scheme.equals("http") && "http".equalsIgnoreCase(from.getScheme()))) {
            throw new IOException("a redirect from " + from.getScheme() + " to " + to.getScheme() + " is not followed");
        }
        return to;
    }

    /** A client that leaves redirects to {@link #http}, so each is checked before it is followed. */
    public static HttpClient defaultClient(Duration connectTimeout) {
        return HttpClient.newBuilder().connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static byte[] readLimited(InputStream body, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = body.read(buffer)) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("the zip is larger than " + maxBytes + " bytes");
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
