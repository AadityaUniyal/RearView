package io.github.aadityauniyal.rearview.ingest;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import java.net.URI;
import java.time.Duration;

/** A feed for tests in this package. */
final class FeedFor {

    static final Feed TEST = new Feed("replay-test", "Test City", "Test Transit",
            URI.create("https://example.org/gtfs.zip"), URI.create("https://example.org/vp.pb"), KeyPlacement.NONE,
            "", Duration.ofSeconds(10), "", FeedStatus.ACTIVE);

    private FeedFor() {
    }
}
