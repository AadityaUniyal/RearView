package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.feed.Secret;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FeedRegistryTest {

    private static final Secret KEY = Secret.of("k-123");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
    private final MemoryFeedStore store = new MemoryFeedStore(FeedRegistry.FIRST_NUMBER);
    private final MemoryFeedKeys keys = new MemoryFeedKeys();
    private final RecordingRunner runner = new RecordingRunner();
    private final FeedRegistry registry = new FeedRegistry(clock);

    @BeforeEach
    void useStores() throws IOException {
        registry.use(store, keys, runner);
    }

    static Feed open(String id) {
        return new Feed(id, "Delhi", "Delhi buses", URI.create("https://example.org/gtfs.zip"),
                URI.create("https://example.org/vp.pb"), KeyPlacement.NONE, "", Duration.ofSeconds(10), "",
                FeedStatus.ACTIVE);
    }

    static Feed keyed(String id, String liveUrl) {
        return new Feed(id, "Delhi", "Delhi buses", URI.create("https://example.org/gtfs.zip"), URI.create(liveUrl),
                KeyPlacement.QUERY_PARAMETER, "key", Duration.ofSeconds(10), "", FeedStatus.ACTIVE);
    }

    @Test
    void anAddedFeedIsKeptStartedAndGivenTheNextNumber() throws IOException {
        FeedSettings first = registry.add(open("delhi-buses"), "delhi", Optional.empty());
        FeedSettings second = registry.add(keyed("mumbai-buses", "https://example.org/m.pb"), "mumbai",
                Optional.of(KEY));

        assertEquals(FeedRegistry.FIRST_NUMBER, first.number());
        assertEquals(FeedRegistry.FIRST_NUMBER + 1, second.number());
        assertEquals(List.of(first, second), store.all());
        assertEquals(List.of("start delhi-buses", "start mumbai-buses"), runner.calls);
        assertEquals(Optional.of(KEY), runner.keys.get("mumbai-buses"));
        assertTrue(registry.hasKey("mumbai-buses"));
        assertFalse(registry.hasKey("delhi-buses"));
        assertEquals("polling", registry.state("delhi-buses").state());
    }

    @Test
    void idsAndShortNamesAreNotShared() throws IOException {
        registry.reserveSlug("sim");
        registry.add(open("delhi-buses"), "delhi", Optional.empty());

        assertThrows(FeedRegistry.ConflictException.class,
                () -> registry.add(open("delhi-buses"), "delhi-2", Optional.empty()));
        assertThrows(FeedRegistry.ConflictException.class,
                () -> registry.add(open("delhi-metro-feeder"), "delhi", Optional.empty()));
        assertThrows(FeedRegistry.ConflictException.class,
                () -> registry.add(open("simulated"), "sim", Optional.empty()));
        FeedSettings other = registry.add(open("noida-buses"), "noida", Optional.empty());
        assertThrows(FeedRegistry.ConflictException.class,
                () -> registry.edit("noida-buses", open("noida-buses"), "delhi", Optional.empty()));
        // A feed keeps its own short name through an edit.
        assertEquals("noida", registry.edit("noida-buses", open("noida-buses"), "noida", Optional.empty()).slug());
        assertEquals(other.number(), registry.find("noida-buses").orElseThrow().number());
    }

    @Test
    void aKeyIsNeededExactlyWhenTheFeedTakesOne() throws IOException {
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> registry.add(keyed("delhi-buses", "https://example.org/vp.pb"), "delhi", Optional.empty()));
        assertEquals("this feed needs a key", missing.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> registry.add(open("delhi-buses"), "delhi", Optional.of(KEY)));
        assertTrue(store.all().isEmpty());
        // A refused feed takes no number.
        assertEquals(FeedRegistry.FIRST_NUMBER,
                registry.add(open("delhi-buses"), "delhi", Optional.empty()).number());
    }

    @Test
    void anEditKeepsTheStoredKeyUnlessTheFeedMovesHost() throws IOException {
        registry.add(keyed("delhi-buses", "https://feeds.example.org/vp.pb"), "delhi", Optional.of(KEY));
        clock.advance(Duration.ofMinutes(1));

        FeedSettings edited = registry.edit("delhi-buses",
                keyed("delhi-buses", "https://FEEDS.example.org:443/v2/vp.pb"), "delhi", Optional.empty());
        assertEquals(Instant.parse("2026-12-01T10:01:00Z"), edited.changedAt());
        assertEquals(Instant.parse("2026-12-01T10:00:00Z"), edited.addedAt());
        assertEquals(Optional.of(KEY), runner.keys.get("delhi-buses"));
        assertEquals(List.of("start delhi-buses", "stop delhi-buses", "start delhi-buses"), runner.calls);

        IllegalArgumentException moved = assertThrows(IllegalArgumentException.class, () -> registry.edit(
                "delhi-buses", keyed("delhi-buses", "https://elsewhere.example.net/vp.pb"), "delhi",
                Optional.empty()));
        assertEquals("the live feed is moving to another host, so give its key again", moved.getMessage());
        assertEquals("https://FEEDS.example.org:443/v2/vp.pb",
                registry.find("delhi-buses").orElseThrow().feed().liveUrl().toString());

        Secret newKey = Secret.of("k-456");
        registry.edit("delhi-buses", keyed("delhi-buses", "https://elsewhere.example.net/vp.pb"), "delhi",
                Optional.of(newKey));
        assertEquals(Optional.of(newKey), keys.get("delhi-buses"));

        // A feed that no longer takes a key loses the stored one.
        registry.edit("delhi-buses", open("delhi-buses"), "delhi", Optional.empty());
        assertEquals(Optional.empty(), keys.get("delhi-buses"));
    }

    @Test
    void theIdCannotChangeAndAnUnknownFeedIsReported() {
        assertThrows(FeedRegistry.NoSuchFeedException.class,
                () -> registry.edit("nowhere", open("nowhere"), "nowhere", Optional.empty()));
        assertThrows(FeedRegistry.NoSuchFeedException.class, () -> registry.pause("nowhere"));
        assertThrows(FeedRegistry.NoSuchFeedException.class, () -> registry.remove("nowhere"));
        assertThrows(IllegalArgumentException.class, () -> {
            registry.add(open("delhi-buses"), "delhi", Optional.empty());
            registry.edit("delhi-buses", open("delhi-buses-2"), "delhi", Optional.empty());
        });
    }

    @Test
    void pausingStopsTheFeedAndResumingStartsIt() throws IOException {
        registry.add(open("delhi-buses"), "delhi", Optional.empty());
        FeedSettings paused = registry.pause("delhi-buses");

        assertEquals(FeedStatus.PAUSED, paused.feed().status());
        assertEquals(FeedStatus.PAUSED, store.all().get(0).feed().status());
        assertTrue(runner.running.isEmpty());
        assertEquals("paused", registry.state("delhi-buses").state());
        // An edit of a paused feed keeps it paused.
        registry.edit("delhi-buses", open("delhi-buses"), "delhi", Optional.empty());
        assertTrue(runner.running.isEmpty());
        assertEquals(FeedStatus.PAUSED, registry.find("delhi-buses").orElseThrow().feed().status());

        registry.resume("delhi-buses");
        assertEquals(FeedStatus.ACTIVE, store.all().get(0).feed().status());
        assertTrue(runner.running.containsKey("delhi-buses"));
    }

    @Test
    void removingForgetsTheFeedAndItsKeyButNeverGivesItsNumberAgain() throws IOException {
        FeedSettings removed = registry.add(keyed("delhi-buses", "https://example.org/vp.pb"), "delhi",
                Optional.of(KEY));
        registry.remove("delhi-buses");

        assertTrue(store.all().isEmpty());
        assertEquals(Optional.empty(), keys.get("delhi-buses"));
        assertTrue(runner.running.isEmpty());
        FeedSettings again = registry.add(open("delhi-buses"), "delhi", Optional.empty());
        assertEquals(removed.number() + 1, again.number());
    }

    @Test
    void storedFeedsAreStartedWhenTheStoreIsUsedAndAFeedWithoutItsKeyWaits() throws IOException {
        MemoryFeedStore stored = new MemoryFeedStore(FeedRegistry.FIRST_NUMBER);
        Instant now = clock.instant();
        stored.put(new FeedSettings(open("delhi-buses"), 2, "delhi", now, now));
        stored.put(new FeedSettings(open("noida-buses").withStatus(FeedStatus.PAUSED), 3, "noida", now, now));
        stored.put(new FeedSettings(keyed("mumbai-buses", "https://example.org/m.pb"), 4, "mumbai", now, now));
        RecordingRunner fresh = new RecordingRunner();

        registry.use(stored, new MemoryFeedKeys(), fresh);

        assertEquals(List.of("start delhi-buses"), fresh.calls);
        assertEquals("paused", registry.state("noida-buses").state());
        assertEquals("needs a key", registry.state("mumbai-buses").state());
        registry.resume("noida-buses");
        assertEquals(List.of("start delhi-buses", "start noida-buses"), fresh.calls);
        registry.pause("mumbai-buses");
        assertThrows(IllegalArgumentException.class, () -> registry.resume("mumbai-buses"));
        assertEquals("paused", registry.state("mumbai-buses").state());
    }

    @Test
    void withoutAMasterKeyAFeedThatNeedsAKeyIsRefusedAndTakesNoNumber() throws IOException {
        registry.use(new MemoryFeedStore(FeedRegistry.FIRST_NUMBER), FeedKeys.WITHOUT_MASTER_KEY, runner);
        FeedKeys.UnavailableException e = assertThrows(FeedKeys.UnavailableException.class,
                () -> registry.add(keyed("delhi-buses", "https://example.org/vp.pb"), "delhi", Optional.of(KEY)));
        assertTrue(e.getMessage().contains("REARVIEW_MASTER_KEY"), e.getMessage());
        assertTrue(registry.all().isEmpty());
        assertEquals(FeedRegistry.FIRST_NUMBER, registry.add(open("delhi-buses"), "delhi", Optional.empty())
                .number());
    }

    @Test
    void settingsRefuseWhatAPageCouldNotShow() {
        Instant now = clock.instant();
        Feed longName = new Feed("delhi-buses", "D".repeat(FeedSettings.MAX_NAME + 1), "Delhi buses",
                URI.create("https://example.org/gtfs.zip"), URI.create("https://example.org/vp.pb"),
                KeyPlacement.NONE, "", Duration.ofSeconds(10), "", FeedStatus.ACTIVE);
        assertThrows(IllegalArgumentException.class, () -> new FeedSettings(longName, 2, "delhi", now, now));
        Feed twoLines = new Feed("delhi-buses", "Delhi\nNCR", "Delhi buses",
                URI.create("https://example.org/gtfs.zip"), URI.create("https://example.org/vp.pb"),
                KeyPlacement.NONE, "", Duration.ofSeconds(10), "", FeedStatus.ACTIVE);
        assertThrows(IllegalArgumentException.class, () -> new FeedSettings(twoLines, 2, "delhi", now, now));
        Feed slow = new Feed("delhi-buses", "Delhi", "Delhi buses", URI.create("https://example.org/gtfs.zip"),
                URI.create("https://example.org/vp.pb"), KeyPlacement.NONE, "", Duration.ofMinutes(6), "",
                FeedStatus.ACTIVE);
        assertThrows(IllegalArgumentException.class, () -> new FeedSettings(slow, 2, "delhi", now, now));
        assertThrows(IllegalArgumentException.class, () -> new FeedSettings(open("delhi-buses"), 2, "Delhi", now,
                now));
        assertThrows(IllegalArgumentException.class, () -> new FeedSettings(open("delhi-buses"), 2, "a--b", now,
                now));
        assertThrows(IllegalArgumentException.class, () -> new FeedSettings(open("delhi-buses"), 0xFFFF, "delhi",
                now, now));
    }

    @Test
    void sameOriginComparesSchemeHostAndPort() {
        assertTrue(FeedRegistry.sameOrigin(URI.create("https://a.example/x"), URI.create("https://A.example:443/y")));
        assertFalse(FeedRegistry.sameOrigin(URI.create("https://a.example/x"), URI.create("http://a.example/x")));
        assertFalse(FeedRegistry.sameOrigin(URI.create("https://a.example/x"), URI.create("https://a.example:8443/")));
        assertFalse(FeedRegistry.sameOrigin(URI.create("https://a.example/x"), URI.create("https://b.example/x")));
    }
}
