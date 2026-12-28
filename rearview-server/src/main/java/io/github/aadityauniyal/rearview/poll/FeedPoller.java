package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.feed.Feed;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Polls one feed. Each call to {@link #poll()} fetches once if the feed is due, hands the result to the listener
 * and returns when the next poll is due.
 *
 * <p>Requests to a publisher never start closer together than the feed's poll interval, also after failures. After
 * consecutive failures the wait doubles each time, up to {@link #MAX_BACKOFF}, so a feed that is down is not
 * hammered; one success brings it back to the normal interval.
 */
public final class FeedPoller {

    /** The longest wait between attempts while a feed keeps failing. */
    public static final Duration MAX_BACKOFF = Duration.ofMinutes(10);

    private final Feed feed;
    private final FeedSource source;
    private final SnapshotListener listener;
    private final Clock clock;
    private Instant lastRequest;
    private Instant nextDue;
    private int consecutiveFailures;
    private long requests;

    public FeedPoller(Feed feed, FeedSource source, SnapshotListener listener, Clock clock) {
        this.feed = feed;
        this.source = source;
        this.listener = listener;
        this.clock = clock;
        this.nextDue = clock.instant();
    }

    public Feed feed() {
        return feed;
    }

    /** Fetches if the feed is due, and returns the time of the next poll. */
    public synchronized Instant poll() {
        Instant now = clock.instant();
        if (now.isBefore(nextDue)) {
            return nextDue;
        }
        lastRequest = now;
        requests++;
        try {
            byte[] bytes = source.fetch();
            consecutiveFailures = 0;
            listener.onSnapshot(feed, now, bytes);
        } catch (IOException | RuntimeException e) {
            consecutiveFailures++;
            listener.onFailure(feed, now, e);
        }
        nextDue = lastRequest.plus(delayAfter(consecutiveFailures));
        return nextDue;
    }

    /** The wait before the next request, given how many requests in a row have failed. */
    Duration delayAfter(int failures) {
        Duration interval = feed.pollInterval();
        if (failures == 0) {
            return interval;
        }
        Duration cap = interval.compareTo(MAX_BACKOFF) > 0 ? interval : MAX_BACKOFF;
        Duration delay = interval;
        for (int i = 0; i < failures && delay.compareTo(cap) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(cap) > 0 ? cap : delay;
    }

    public synchronized int consecutiveFailures() {
        return consecutiveFailures;
    }

    public synchronized long requests() {
        return requests;
    }
}
