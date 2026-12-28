package io.github.aadityauniyal.rearview.core;

import io.github.aadityauniyal.sediment.CompactionFilter;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Drops raw pings older than their feed's retention period while Sediment compacts, so expiry costs no extra
 * reads or writes. Stop arrivals and hourly summaries are never dropped: they are the history RearView keeps.
 *
 * <p>Age is measured from the ping's own time, which is in its key, against the clock. A feed with no retention
 * set keeps everything. Retention is eventual: an expired ping disappears when a compaction next passes over
 * it, so set {@code Options.withMaxFileAge} to bound how long a quiet level can keep one.
 *
 * <p>The route index entry and the ping it points to may expire in different compactions. Either order is
 * safe: a route query skips an entry whose ping is gone, and a ping with no index entry is still found by
 * vehicle until it expires too.
 */
public final class RetentionFilter implements CompactionFilter {

    private final Map<Integer, Long> retentionMillis = new ConcurrentHashMap<>();
    private final Clock clock;

    public RetentionFilter(Clock clock) {
        this.clock = clock;
    }

    /** Keeps a feed's raw pings for this long; takes effect from the next compaction. */
    public void setRetention(int feed, Duration retention) {
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("retention must be positive");
        }
        retentionMillis.put(feed, retention.toMillis());
    }

    /** Keeps a feed's raw pings for good. */
    public void clearRetention(int feed) {
        retentionMillis.remove(feed);
    }

    @Override
    public boolean shouldDrop(byte[] key, byte[] value) {
        KeySpace space = Keys.spaceOf(key);
        if (space != KeySpace.PINGS_BY_VEHICLE && space != KeySpace.PINGS_BY_ROUTE) {
            return false;
        }
        Long keep = retentionMillis.get(Keys.feedOf(key));
        if (keep == null) {
            return false;
        }
        return Keys.timeOf(key) < clock.millis() - keep;
    }
}
