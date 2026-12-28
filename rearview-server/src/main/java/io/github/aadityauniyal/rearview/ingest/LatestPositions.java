package io.github.aadityauniyal.rearview.ingest;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import java.io.IOException;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The latest ping of each vehicle of one feed, held in memory, so the live view needs no scan of the store. It is
 * kept up to date by writing through {@link #watching(PingStore)}. A vehicle that has said nothing for
 * {@link #KEEP} is forgotten, so vehicles that leave service do not pile up.
 */
public final class LatestPositions {

    /** How long a vehicle's last ping is kept after the newest ping of the feed. */
    public static final Duration KEEP = Duration.ofHours(1);

    private final int feed;
    private final Map<String, Ping> latest = new HashMap<>();
    private long newest = Long.MIN_VALUE;

    public LatestPositions(int feed) {
        if (feed < 0 || feed > Ping.MAX_FEED) {
            throw new IllegalArgumentException("feed number must be 0 to " + Ping.MAX_FEED);
        }
        this.feed = feed;
    }

    /** Takes in pings that were stored. Pings of other feeds, and older pings of a vehicle, change nothing. */
    public synchronized void add(List<Ping> pings) {
        for (Ping ping : pings) {
            if (ping.feed() != feed) {
                continue;
            }
            latest.merge(ping.vehicleId(), ping,
                    (held, offered) -> offered.timestampMillis() > held.timestampMillis() ? offered : held);
            newest = Math.max(newest, ping.timestampMillis());
        }
        long forgetBefore = newest - KEEP.toMillis();
        latest.values().removeIf(ping -> ping.timestampMillis() < forgetBefore);
    }

    /** Each vehicle's latest ping if it is at or after {@code millis}, in order of vehicle id. */
    public synchronized List<Ping> since(long millis) {
        return latest.values().stream().filter(ping -> ping.timestampMillis() >= millis)
                .sorted(Comparator.comparing(Ping::vehicleId)).toList();
    }

    /** Vehicles held. */
    public synchronized int size() {
        return latest.size();
    }

    /**
     * A store that is {@code store} except that every batch it writes is also taken in here, after the write
     * succeeds, so the board never shows a ping the store does not have.
     */
    public PingStore watching(PingStore store) {
        return new PingStore() {
            @Override
            public void write(List<Ping> pings) throws IOException {
                store.write(pings);
                add(pings);
            }

            @Override
            public List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis, int limit)
                    throws IOException {
                return store.vehicleTrack(feed, vehicleId, fromMillis, toMillis, limit);
            }

            @Override
            public List<Ping> routePings(int feed, String routeId, long fromMillis, long toMillis, int limit)
                    throws IOException {
                return store.routePings(feed, routeId, fromMillis, toMillis, limit);
            }

            @Override
            public void sync() throws IOException {
                store.sync();
            }

            @Override
            public void close() throws IOException {
                store.close();
            }
        };
    }
}
