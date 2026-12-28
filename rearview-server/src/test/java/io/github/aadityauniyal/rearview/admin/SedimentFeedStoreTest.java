package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SedimentFeedStoreTest {

    @TempDir
    Path directory;

    private static FeedSettings settings(String id, int number, String slug) {
        Feed feed = new Feed(id, "Delhi – NCR", "Delhi buses", URI.create("https://example.org/gtfs.zip?v=2"),
                URI.create("https://feeds.example.org/vp.pb"), KeyPlacement.HEADER, "X-Api-Key",
                Duration.ofMillis(12_500), "CC BY 4.0, credit the publisher\non every page", FeedStatus.PAUSED);
        return new FeedSettings(feed, number, slug, Instant.parse("2026-12-01T10:00:00Z"),
                Instant.parse("2026-12-02T11:30:00.123Z"));
    }

    @Test
    void feedsAndTheNextNumberSurviveAReopen() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SedimentFeedStore store = new SedimentFeedStore(engine, FeedRegistry.FIRST_NUMBER);
            assertEquals(2, store.takeNumber());
            assertEquals(3, store.takeNumber());
            store.put(settings("mumbai-buses", 3, "mumbai"));
            store.put(settings("delhi-buses", 2, "delhi"));
            store.put(settings("noida-buses", 4, "noida"));
            store.remove("noida-buses");
        }
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SedimentFeedStore store = new SedimentFeedStore(engine, FeedRegistry.FIRST_NUMBER);
            assertEquals(List.of(settings("delhi-buses", 2, "delhi"), settings("mumbai-buses", 3, "mumbai")),
                    store.all());
            assertEquals(4, store.takeNumber(), "numbers already given out are not given again");
        }
    }

    @Test
    void anUnreadableRecordIsReportedNotGuessed() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            byte[] value = SedimentFeedStore.encode(settings("delhi-buses", 2, "delhi"));
            value[0] = 9;
            engine.put(Keys.feedSettings("delhi-buses"), value);
            SedimentFeedStore store = new SedimentFeedStore(engine, FeedRegistry.FIRST_NUMBER);
            IOException e = assertThrows(IOException.class, store::all);
            assertTrue(e.getMessage().contains("cannot read"), e.getMessage());
        }
    }

    @Test
    void numbersRunOutBeforeTheServersOwnRange() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SedimentFeedStore store = new SedimentFeedStore(engine, Keys.SERVER - 1);
            assertEquals(Keys.SERVER - 1, store.takeNumber());
            assertThrows(IOException.class, store::takeNumber);
        }
    }
}
