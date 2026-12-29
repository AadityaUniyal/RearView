package io.github.aadityauniyal.rearview.gtfs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.aadityauniyal.rearview.feed.FeedHosts;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfsLoader.Outcome;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfsLoader.Response;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StaticGtfsLoaderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-01T00:00:00Z"), ZoneOffset.UTC);

    /** Answers from a script, and remembers the validators each request sent. */
    private static final class Scripted implements StaticGtfsLoader.Fetcher {
        final Deque<Object> answers = new ArrayDeque<>();
        final List<String> sent = new ArrayList<>();

        @Override
        public Response fetch(Optional<String> etag, Optional<String> lastModified) throws IOException {
            sent.add(etag.orElse("-") + " " + lastModified.orElse("-"));
            Object next = answers.removeFirst();
            if (next instanceof IOException e) {
                throw e;
            }
            return (Response) next;
        }
    }

    private static Response ok(byte[] zip, String etag) {
        return new Response(200, zip, Optional.of(etag), Optional.of("Sun, 01 Mar 2026 00:00:00 GMT"));
    }

    private static byte[] withTrips(String trips) {
        Map<String, String> files = GtfsZips.small();
        files.put("trips.txt", "route_id,service_id,trip_id\n" + trips);
        return GtfsZips.zip(files);
    }

    @Test
    void loadsOnceThenSkipsWhatDidNotChangeAndKeepsTheOldVersionOnBadUploads() {
        Scripted fetcher = new Scripted();
        StaticGtfsLoader loader = new StaticGtfsLoader(fetcher, new GtfsReader(), CLOCK);
        assertEquals(Optional.empty(), loader.current());

        byte[] first = withTrips("R1,WK,T1\n");
        fetcher.answers.add(ok(first, "\"v1\""));
        assertEquals(Outcome.LOADED, loader.refresh().outcome());
        StaticGtfs loaded = loader.current().orElseThrow();
        assertEquals(Optional.of(CLOCK.instant()), loader.loadedAt());

        fetcher.answers.add(new Response(304, new byte[0], Optional.empty(), Optional.empty()));
        assertEquals(Outcome.UNCHANGED, loader.refresh().outcome());
        fetcher.answers.add(ok(first.clone(), "\"v1-again\""));
        assertEquals(Outcome.UNCHANGED, loader.refresh().outcome());
        assertSame(loaded, loader.current().orElseThrow(), "the same bytes are not parsed again");

        fetcher.answers.add(ok("not a zip".getBytes(), "\"broken\""));
        StaticGtfsLoader.Refresh broken = loader.refresh();
        assertEquals(Outcome.FAILED, broken.outcome());
        assertTrue(broken.message().contains("previous one stays"), broken.message());
        fetcher.answers.add(ok(withTrips(""), "\"empty\""));
        assertEquals(Outcome.FAILED, loader.refresh().outcome());
        fetcher.answers.add(new Response(503, new byte[0], Optional.empty(), Optional.empty()));
        assertEquals(Outcome.FAILED, loader.refresh().outcome());
        fetcher.answers.add(new IOException("connection reset"));
        assertEquals(Outcome.FAILED, loader.refresh().outcome());
        assertSame(loaded, loader.current().orElseThrow());

        fetcher.answers.add(ok(withTrips("R1,WK,T1\nR1,WK,T2\n"), "\"v2\""));
        assertEquals(Outcome.UPDATED, loader.refresh().outcome());
        assertEquals(2, loader.current().orElseThrow().trips().size());

        assertEquals(List.of("- -", "\"v1\" Sun, 01 Mar 2026 00:00:00 GMT", "\"v1\" Sun, 01 Mar 2026 00:00:00 GMT",
                "\"v1-again\" Sun, 01 Mar 2026 00:00:00 GMT"), fetcher.sent.subList(0, 4));
    }

    @Test
    void aFirstFetchThatFailsLeavesNothingLoaded() {
        Scripted fetcher = new Scripted();
        StaticGtfsLoader loader = new StaticGtfsLoader(fetcher, new GtfsReader(), CLOCK);
        fetcher.answers.add(new Response(304, new byte[0], Optional.empty(), Optional.empty()));
        assertEquals(Outcome.FAILED, loader.refresh().outcome());
        assertEquals(Optional.empty(), loader.current());
    }

    @Test
    void theHttpFetcherChecksEveryHostItIsRedirectedTo() throws IOException {
        byte[] zip = withTrips("R1,WK,T1\n");
        List<String> seen = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            seen.add(path);
            if (path.equals("/gtfs.zip")) {
                exchange.getResponseHeaders().add("Location", "/mirror/gtfs.zip");
                exchange.sendResponseHeaders(302, -1);
            } else if (path.equals("/loop")) {
                exchange.getResponseHeaders().add("Location", "/loop");
                exchange.sendResponseHeaders(301, -1);
            } else if (path.equals("/to-file")) {
                exchange.getResponseHeaders().add("Location", "file:///etc/passwd");
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.sendResponseHeaders(200, zip.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(zip);
                }
            }
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            // Stands in for a private address: anything under /mirror is refused.
            FeedHosts.Check hosts = url -> {
                if (url.getPath().startsWith("/mirror")) {
                    throw new IOException("the host is a private or local address");
                }
            };
            StaticGtfsLoader followed = new StaticGtfsLoader(StaticGtfsLoader.http(URI.create(base + "/gtfs.zip"),
                    StaticGtfsLoader.defaultClient(Duration.ofSeconds(5)), Duration.ofSeconds(5), 1 << 20,
                    FeedHosts.any()), new GtfsReader(), CLOCK);
            assertEquals(Outcome.LOADED, followed.refresh().outcome());
            assertEquals(List.of("/gtfs.zip", "/mirror/gtfs.zip"), seen);

            seen.clear();
            StaticGtfsLoader checked = new StaticGtfsLoader(StaticGtfsLoader.http(URI.create(base + "/gtfs.zip"),
                    StaticGtfsLoader.defaultClient(Duration.ofSeconds(5)), Duration.ofSeconds(5), 1 << 20, hosts),
                    new GtfsReader(), CLOCK);
            StaticGtfsLoader.Refresh refused = checked.refresh();
            assertEquals(Outcome.FAILED, refused.outcome());
            assertTrue(refused.message().contains("private or local address"), refused.message());
            assertEquals(List.of("/gtfs.zip"), seen, "the redirect's target was never asked");

            for (String path : new String[] {"/loop", "/to-file"}) {
                StaticGtfsLoader bad = new StaticGtfsLoader(StaticGtfsLoader.http(URI.create(base + path),
                        StaticGtfsLoader.defaultClient(Duration.ofSeconds(5)), Duration.ofSeconds(5), 1 << 20,
                        FeedHosts.any()), new GtfsReader(), CLOCK);
                assertEquals(Outcome.FAILED, bad.refresh().outcome(), path);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void theHttpFetcherSendsValidatorsAndHonoursNotModified() throws IOException {
        byte[] zip = withTrips("R1,WK,T1\n");
        List<String> seen = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/gtfs.zip", exchange -> {
            String ifNoneMatch = exchange.getRequestHeaders().getFirst("If-None-Match");
            seen.add(String.valueOf(ifNoneMatch));
            if ("\"abc\"".equals(ifNoneMatch)) {
                exchange.sendResponseHeaders(304, -1);
            } else {
                exchange.getResponseHeaders().add("ETag", "\"abc\"");
                exchange.sendResponseHeaders(200, zip.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(zip);
                }
            }
            exchange.close();
        });
        server.start();
        try {
            URI url = URI.create("http://localhost:" + server.getAddress().getPort() + "/gtfs.zip");
            StaticGtfsLoader loader = new StaticGtfsLoader(StaticGtfsLoader.http(url,
                    StaticGtfsLoader.defaultClient(Duration.ofSeconds(5)), Duration.ofSeconds(5), 1 << 20),
                    new GtfsReader(), CLOCK);
            assertEquals(Outcome.LOADED, loader.refresh().outcome());
            assertEquals(Outcome.UNCHANGED, loader.refresh().outcome());
            assertEquals(List.of("null", "\"abc\""), seen);

            StaticGtfsLoader tooSmall = new StaticGtfsLoader(StaticGtfsLoader.http(url,
                    StaticGtfsLoader.defaultClient(Duration.ofSeconds(5)), Duration.ofSeconds(5), 100),
                    new GtfsReader(), CLOCK);
            StaticGtfsLoader.Refresh refused = tooSmall.refresh();
            assertEquals(Outcome.FAILED, refused.outcome());
            assertTrue(refused.message().contains("larger than 100 bytes"), refused.message());
        } finally {
            server.stop(0);
        }
    }
}
