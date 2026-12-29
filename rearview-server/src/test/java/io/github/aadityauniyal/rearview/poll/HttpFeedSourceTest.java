package io.github.aadityauniyal.rearview.poll;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedHosts;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.feed.Secret;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpFeedSourceTest {

    private static final String KEY = "s3cr3t&key";

    private HttpServer server;
    private final AtomicReference<HttpExchange> last = new AtomicReference<>();
    private volatile int status = 200;
    private volatile byte[] body = {8, 1};
    private volatile long delayMillis;
    private volatile String location;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            last.set(exchange);
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (location != null) {
                exchange.getResponseHeaders().add("Location", location);
            }
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            } catch (IOException e) {
                // The client gave up.
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Feed feed(KeyPlacement placement, String keyName) {
        return new Feed("city", "City", "Transit", URI.create("https://example.org/g.zip"),
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/vp.pb?format=pb"), placement,
                keyName, Duration.ofSeconds(10), "", FeedStatus.ACTIVE);
    }

    private HttpFeedSource source(Feed feed, long maxBytes, Duration timeout) {
        Optional<Secret> key = feed.needsKey() ? Optional.of(Secret.of(KEY)) : Optional.empty();
        return new HttpFeedSource(feed, key, HttpFeedSource.defaultClient(Duration.ofSeconds(2)), timeout, maxBytes);
    }

    private HttpFeedSource source(Feed feed) {
        return source(feed, HttpFeedSource.DEFAULT_MAX_BYTES, Duration.ofSeconds(5));
    }

    private static String everything(Exception e) {
        StringWriter text = new StringWriter();
        e.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    @Test
    void refusesAPrivateHostBeforeSendingAnything() {
        Feed feed = feed(KeyPlacement.QUERY_PARAMETER, "key");
        HttpFeedSource source = new HttpFeedSource(feed, Optional.of(Secret.of(KEY)),
                HttpFeedSource.defaultClient(Duration.ofSeconds(2)), Duration.ofSeconds(5),
                HttpFeedSource.DEFAULT_MAX_BYTES, FeedHosts.publicOnly());
        FeedFetchException refused = assertThrows(FeedFetchException.class, source::fetch);
        assertTrue(refused.getMessage().contains("private or local address"), refused.getMessage());
        assertFalse(refused.getMessage().contains("s3cr3t"), "the key stays out of the message");
        assertEquals(null, last.get(), "no request reached the server");
    }

    @Test
    void sendsTheKeyInTheQuery() throws IOException {
        assertArrayEquals(new byte[] {8, 1}, source(feed(KeyPlacement.QUERY_PARAMETER, "key")).fetch());
        assertEquals("format=pb&key=s3cr3t%26key", last.get().getRequestURI().getRawQuery());
    }

    @Test
    void sendsTheKeyInAHeader() throws IOException {
        source(feed(KeyPlacement.HEADER, "X-Api-Key")).fetch();
        assertEquals(KEY, last.get().getRequestHeaders().getFirst("X-Api-Key"));
        assertEquals("format=pb", last.get().getRequestURI().getRawQuery());
    }

    @Test
    void errorsNameTheStatusButNeverTheKey() {
        status = 403;
        body = "forbidden".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        FeedFetchException e = assertThrows(FeedFetchException.class,
                () -> source(feed(KeyPlacement.QUERY_PARAMETER, "key")).fetch());
        assertEquals(403, e.status());
        assertTrue(e.getMessage().contains("HTTP 403"), e.getMessage());
        assertFalse(everything(e).contains("s3cr3t"), everything(e));
    }

    @Test
    void timeoutsNeverCarryTheKey() {
        delayMillis = 1500;
        FeedFetchException e = assertThrows(FeedFetchException.class,
                () -> source(feed(KeyPlacement.QUERY_PARAMETER, "key"), 1 << 20, Duration.ofMillis(200)).fetch());
        assertEquals(0, e.status());
        assertFalse(everything(e).contains("s3cr3t"), everything(e));
    }

    @Test
    void refusesRedirectsAndNamesOnlyTheHost() {
        status = 302;
        body = new byte[0];
        location = "https://other.example.net/feed?key=" + KEY;
        FeedFetchException e = assertThrows(FeedFetchException.class,
                () -> source(feed(KeyPlacement.HEADER, "X-Api-Key")).fetch());
        assertTrue(e.getMessage().contains("redirected to other.example.net"), e.getMessage());
        assertFalse(everything(e).contains("s3cr3t"));
    }

    @Test
    void refusesResponsesOverTheLimit() {
        body = new byte[5000];
        FeedFetchException e = assertThrows(FeedFetchException.class,
                () -> source(feed(KeyPlacement.NONE, ""), 4096, Duration.ofSeconds(5)).fetch());
        assertTrue(e.getMessage().contains("larger than 4096 bytes"));
    }

    @Test
    void anUnreachableHostIsAFailureWithoutTheKey() throws IOException {
        int port = server.getAddress().getPort();
        server.stop(0);
        Feed feed = new Feed("city", "City", "Transit", URI.create("https://example.org/g.zip"),
                URI.create("http://127.0.0.1:" + port + "/vp.pb"), KeyPlacement.QUERY_PARAMETER, "key",
                Duration.ofSeconds(10), "", FeedStatus.ACTIVE);
        FeedFetchException e = assertThrows(FeedFetchException.class, () -> source(feed).fetch());
        assertFalse(everything(e).contains("s3cr3t"));
        start();
    }

    @Test
    void scrubsRawAndEncodedKeys() {
        HttpFeedSource source = source(feed(KeyPlacement.QUERY_PARAMETER, "key"));
        assertEquals("a [redacted] b [redacted]", source.scrub("a " + KEY + " b s3cr3t%26key"));
    }

    @Test
    void aFeedThatNeedsAKeyCannotBeBuiltWithout() {
        Feed feed = feed(KeyPlacement.HEADER, "X-Api-Key");
        assertThrows(IllegalArgumentException.class, () -> new HttpFeedSource(feed, Optional.empty(),
                HttpFeedSource.defaultClient(Duration.ofSeconds(1)), Duration.ofSeconds(1), 1024));
    }
}
