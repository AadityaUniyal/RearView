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

    @Test
    void aStoppedFeedIsNotPolledAgainWhileOthersGoOn() throws Exception {
        // A clock that moves on a poll interval each time it is read, so every poll is due at once.
        java.util.concurrent.atomic.AtomicLong seconds = new java.util.concurrent.atomic.AtomicLong(1_800_000_000L);
        Clock fast = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return java.time.ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public java.time.Instant instant() {
                return java.time.Instant.ofEpochSecond(seconds.addAndGet(5));
            }
        };
        SnapshotListener quiet = new SnapshotListener() {
            @Override
            public void onSnapshot(Feed f, java.time.Instant at, byte[] bytes) {
            }

            @Override
            public void onFailure(Feed f, java.time.Instant at, Exception error) {
            }
        };
        java.util.concurrent.atomic.AtomicInteger stoppedFetches = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger otherFetches = new java.util.concurrent.atomic.AtomicInteger();
        try (PollingService service = new PollingService(2, fast)) {
            FeedPoller stopped = new FeedPoller(feed("stopped", FeedStatus.ACTIVE), () -> {
                stoppedFetches.incrementAndGet();
                return new byte[] {1};
            }, quiet, fast);
            service.start(stopped);
            service.start(new FeedPoller(feed("other", FeedStatus.ACTIVE), () -> {
                otherFetches.incrementAndGet();
                return new byte[] {1};
            }, quiet, fast));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (stoppedFetches.get() < 3 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertTrue(stoppedFetches.get() >= 3, "polled " + stoppedFetches.get() + " times before the stop");
            service.stop(stopped);
            Thread.sleep(50);
            int atStop = stoppedFetches.get();
            int otherAtStop = otherFetches.get();
            // Not a fixed pause, which a busy machine can sleep through without a poll: wait until the other feed has
            // been polled a few more times, so the stopped one had as many chances to be polled again.
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (otherFetches.get() < otherAtStop + 3 && System.nanoTime() < until) {
                Thread.sleep(5);
            }
            assertTrue(otherFetches.get() >= otherAtStop + 3, "the other feed is still polled");
            assertEquals(atStop, stoppedFetches.get(), "no poll after the stop");
            assertEquals(1, service.pollers().size());
        }
    }
}
