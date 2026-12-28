package io.github.aadityauniyal.rearview.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FeedTest {

    private static Feed feed(String id) {
        return new Feed(id, "Test City", "Test Transit", URI.create("https://example.org/gtfs.zip"),
                URI.create("https://example.org/vp.pb"), KeyPlacement.NONE, "", Duration.ofSeconds(10), "",
                FeedStatus.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"delhi-buses", "a", "x1", "city-2-night"})
    void acceptsPathSafeIds(String id) {
        assertEquals(id, feed(id).id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-a", "a-", "Delhi", "a/b", "..", "a b", "a.b",
            "this-id-is-far-too-long-to-be-a-feed-name-ok"})
    void rejectsIdsThatAreNotPathSafe(String id) {
        assertThrows(IllegalArgumentException.class, () -> feed(id));
    }

    @Test
    void requiresHttpUrlsWithoutCredentials() {
        assertThrows(IllegalArgumentException.class, () -> Feeds.open("ftp://example.org/vp.pb"));
        assertThrows(IllegalArgumentException.class, () -> Feeds.open("file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> Feeds.open("https://user:pass@example.org/vp.pb"));
        assertThrows(IllegalArgumentException.class, () -> Feeds.open("/relative/vp.pb"));
    }

    @Test
    void refusesPollingFasterThanTheFloor() {
        assertThrows(IllegalArgumentException.class, () -> new Feed("a", "c", "g",
                URI.create("https://example.org/g.zip"), URI.create("https://example.org/vp"), KeyPlacement.NONE,
                "", Duration.ofSeconds(4), "", FeedStatus.ACTIVE));
    }

    @Test
    void keyNameMatchesPlacement() {
        assertThrows(IllegalArgumentException.class,
                () -> Feeds.withKey(KeyPlacement.NONE, "key", "https://example.org/vp"));
        assertThrows(IllegalArgumentException.class,
                () -> Feeds.withKey(KeyPlacement.HEADER, "", "https://example.org/vp"));
        assertThrows(IllegalArgumentException.class,
                () -> Feeds.withKey(KeyPlacement.QUERY_PARAMETER, "key=x", "https://example.org/vp"));
    }

    @Test
    void addsAQueryKeyToExistingQuery() {
        Feed feed = Feeds.withKey(KeyPlacement.QUERY_PARAMETER, "key", "https://example.org/vp.pb?format=pb");
        URI uri = feed.liveRequestUri(Optional.of(Secret.of("a b&c")));
        assertEquals("https://example.org/vp.pb?format=pb&key=a+b%26c", uri.toString());
        assertEquals("https://example.org/vp.pb?format=pb", feed.liveUrl().toString());
    }

    @Test
    void addsAQueryKeyWhenThereIsNoQuery() {
        Feed feed = Feeds.withKey(KeyPlacement.QUERY_PARAMETER, "key", "https://example.org/vp.pb");
        assertEquals("https://example.org/vp.pb?key=k1",
                feed.liveRequestUri(Optional.of(Secret.of("k1"))).toString());
    }

    @Test
    void headerKeysLeaveTheUrlAlone() {
        Feed feed = Feeds.withKey(KeyPlacement.HEADER, "X-Api-Key", "https://example.org/vp.pb");
        assertEquals(feed.liveUrl(), feed.liveRequestUri(Optional.of(Secret.of("k1"))));
    }

    @Test
    void aFeedThatNeedsAKeyRefusesToBuildARequestWithout() {
        Feed feed = Feeds.withKey(KeyPlacement.HEADER, "X-Api-Key", "https://example.org/vp.pb");
        assertTrue(feed.needsKey());
        assertThrows(IllegalStateException.class, () -> feed.liveRequestUri(Optional.empty()));
        assertFalse(Feeds.open("https://example.org/vp.pb").needsKey());
    }

    @Test
    void secretsNeverPrint() {
        Secret secret = Secret.of("hunter2-key");
        assertEquals("[redacted]", secret.toString());
        assertFalse(String.valueOf(new Holder(secret)).contains("hunter2"));
        assertEquals("hunter2-key", secret.reveal());
        assertThrows(IllegalArgumentException.class, () -> Secret.of(" "));
    }

    private record Holder(Secret secret) {
    }

    @Test
    void pausingKeepsEverythingElse() {
        Feed feed = Feeds.open("https://example.org/vp.pb");
        Feed paused = feed.withStatus(FeedStatus.PAUSED);
        assertEquals(FeedStatus.PAUSED, paused.status());
        assertEquals(feed, paused.withStatus(FeedStatus.ACTIVE));
    }
}
