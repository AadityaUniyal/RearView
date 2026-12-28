package io.github.aadityauniyal.rearview.poll;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class PollingServiceTest {

    private static Feed feed(String id, FeedStatus status) {
        return new Feed(id, "City", "Transit", URI.create("https://example.org/g.zip"),
                URI.create("https://example.org/" + id), io.github.aadityauniyal.rearview.feed.KeyPlacement.NONE, "",
                Duration.ofSeconds(5), "", status);
    }

    @Test
    void aFailingFeedDoesNotStopAHealthyOneAndPausedFeedsAreNotPolled() throws Exception {
        CountDownLatch healthy = new CountDownLatch(2);
        Recording heard = new Recording() {
            @Override
            public void onSnapshot(Feed f, java.time.Instant at, byte[] bytes) {
                super.onSnapshot(f, at, bytes);
                healthy.countDown();
            }
        };
        Clock clock = Clock.systemUTC();
        try (PollingService service = new PollingService(2, clock)) {
            service.start(new FeedPoller(feed("broken", FeedStatus.ACTIVE), () -> {
                throw new IOException("down");
            }, heard, clock));
            service.start(new FeedPoller(feed("paused", FeedStatus.PAUSED), () -> new byte[] {1}, heard, clock));
            service.start(new FeedPoller(feed("good", FeedStatus.ACTIVE), () -> new byte[] {1}, heard, clock));
            // The second poll of the good feed comes one interval after the first.
            assertTrue(healthy.await(8, TimeUnit.SECONDS), "the healthy feed was polled " + heard.snapshots.size());
            assertEquals(2, service.pollers().size());
        }
        assertTrue(heard.feeds.stream().noneMatch("paused"::equals));
        assertTrue(heard.feeds.contains("broken"));
    }
}
