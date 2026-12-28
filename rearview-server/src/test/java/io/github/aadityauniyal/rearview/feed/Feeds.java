package io.github.aadityauniyal.rearview.feed;

import java.net.URI;
import java.time.Duration;

/** Feeds for tests. */
final class Feeds {

    private Feeds() {
    }

    static Feed withKey(KeyPlacement placement, String keyName, String liveUrl) {
        return new Feed("test-city", "Test City", "Test Transit", URI.create("https://example.org/gtfs.zip"),
                URI.create(liveUrl), placement, keyName, Duration.ofSeconds(10), "test data only",
                FeedStatus.ACTIVE);
    }

    static Feed open(String liveUrl) {
        return withKey(KeyPlacement.NONE, "", liveUrl);
    }
}
