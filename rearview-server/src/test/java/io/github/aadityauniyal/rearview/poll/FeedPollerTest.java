package io.github.aadityauniyal.rearview.poll;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class FeedPollerTest {

    static Feed feed(int seconds) {
        return new Feed("city", "City", "Transit", URI.create("https://example.org/g.zip"),
                URI.create("https://example.org/vp"), KeyPlacement.NONE, "", Duration.ofSeconds(seconds), "",
                FeedStatus.ACTIVE);
    }

    @Test
    void pollsOncePerIntervalHoweverOftenItIsAsked() {
        TestClock clock = new TestClock(Instant.parse("2026-03-02T08:00:00Z"));
        Recording heard = new Recording();
        FeedPoller poller = new FeedPoller(feed(30), () -> new byte[] {1}, heard, clock);
        assertEquals(clock.instant().plusSeconds(30), poller.poll());
        for (int i = 0; i < 29; i++) {
            clock.advance(Duration.ofSeconds(1));
            poller.poll();
        }
        assertEquals(1, poller.requests());
        clock.advance(Duration.ofSeconds(1));
        poller.poll();
        assertEquals(2, poller.requests());
        assertEquals(2, heard.snapshots.size());
    }

    @Test
    void backsOffWhileFailingAndRecoversOnSuccess() {
        TestClock clock = new TestClock(Instant.parse("2026-03-02T08:00:00Z"));
        Recording heard = new Recording();
        AtomicBoolean down = new AtomicBoolean(true);
        FeedSource source = () -> {
            if (down.get()) {
                throw new IOException("down");
            }
            return new byte[] {1};
        };
        FeedPoller poller = new FeedPoller(feed(30), source, heard, clock);
        long[] waits = new long[8];
        for (int i = 0; i < waits.length; i++) {
            Instant next = poller.poll();
            waits[i] = Duration.between(clock.instant(), next).toSeconds();
            clock.advance(Duration.ofSeconds(waits[i]));
        }
        assertEquals("[60, 120, 240, 480, 600, 600, 600, 600]", java.util.Arrays.toString(waits));
        assertEquals(8, poller.consecutiveFailures());
        assertEquals(8, heard.failures.size());

        down.set(false);
        Instant next = poller.poll();
        assertEquals(30, Duration.between(clock.instant(), next).toSeconds());
        assertEquals(0, poller.consecutiveFailures());
    }

    @Test
    void aFeedSlowerThanTheBackoffCapKeepsItsInterval() {
        FeedPoller poller = new FeedPoller(feed(900), () -> new byte[0], new Recording(),
                new TestClock(Instant.EPOCH));
        assertEquals(Duration.ofSeconds(900), poller.delayAfter(0));
        assertEquals(Duration.ofSeconds(900), poller.delayAfter(5));
    }

    @Test
    void runtimeErrorsCountAsFailures() {
        Recording heard = new Recording();
        FeedPoller poller = new FeedPoller(feed(10), () -> {
            throw new IllegalStateException("bug");
        }, heard, new TestClock(Instant.EPOCH));
        poller.poll();
        assertEquals(1, heard.failures.size());
        assertEquals(1, poller.consecutiveFailures());
    }
}
