package io.github.aadityauniyal.rearview.ingest;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.feed.FeedParser;
import io.github.aadityauniyal.rearview.feed.FeedSnapshot;
import io.github.aadityauniyal.rearview.feed.VehiclePing;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns one feed's snapshots into stored pings.
 *
 * <p>A live feed repeats each vehicle's last report until the vehicle sends a new one, so most pings in a
 * snapshot were stored already. The ingester remembers the latest time written for each vehicle and skips any
 * ping at or before it. The memory is only an optimisation: after a restart it is empty, the first snapshot
 * writes its pings again, and since a ping's key is its vehicle and time, the rewrite changes nothing.
 *
 * <p>Each snapshot becomes one {@link PingStore#write} call, so a crash keeps a snapshot whole or not at all.
 * The memory is updated only after the write succeeds, so a failed write is retried by the next snapshot.
 *
 * <p>Pings for an hour reliability has already finished are stored like any other, and the hour is marked
 * through {@link LateHours} to be summarized again.
 *
 * <p>A ping uses the vehicle's own time. Without one, the feed header's time is used and the ping is marked.
 * Pings stamped more than an hour after the fetch are left out: a clock that far ahead would put a bus's
 * report into a future hour that has not happened.
 */
public final class Ingester {

    /** How far after the fetch a ping's time may be before it is treated as a broken clock. */
    public static final Duration MAX_AHEAD = Duration.ofHours(1);

    private final PingStore store;
    private final int feed;
    private final LateHours lateHours;
    private final Map<String, Long> lastWritten = new HashMap<>();

    public Ingester(PingStore store, int feed) {
        this(store, feed, LateHours.NONE);
    }

    /** An ingester that tells reliability about pings for hours it has already finished. */
    public Ingester(PingStore store, int feed, LateHours lateHours) {
        this.store = store;
        this.feed = feed;
        this.lateHours = lateHours;
    }

    /** Parses and stores one snapshot. Bytes that are not GTFS-Realtime throw and store nothing. */
    public synchronized IngestResult ingest(Instant fetchedAt, byte[] bytes) throws IOException {
        FeedSnapshot snapshot = FeedParser.parse(bytes);
        long fetchedMillis = fetchedAt.toEpochMilli();
        long latestAllowed = fetchedMillis + MAX_AHEAD.toMillis();
        List<Ping> pings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int unchanged = 0;
        int duplicates = 0;
        int withoutTime = 0;
        int future = 0;
        for (VehiclePing vehicle : snapshot.pings()) {
            if (!seen.add(vehicle.vehicleId())) {
                duplicates++;
                continue;
            }
            boolean fromHeader = !vehicle.hasTimestamp();
            long seconds = fromHeader ? snapshot.headerTimestampSeconds() : vehicle.timestampSeconds();
            if (seconds <= 0) {
                withoutTime++;
                continue;
            }
            long millis = seconds * 1000;
            if (millis > latestAllowed) {
                future++;
                continue;
            }
            Long previous = lastWritten.get(vehicle.vehicleId());
            if (previous != null && millis <= previous) {
                unchanged++;
                continue;
            }
            pings.add(Ping.of(feed, vehicle.vehicleId(), millis, vehicle.latitude(), vehicle.longitude(),
                    vehicle.bearing(), vehicle.speed(), vehicle.routeId(), vehicle.tripId(), fetchedMillis,
                    fromHeader));
        }
        int late = pings.isEmpty() ? 0 : lateHours.beforeWrite(pings);
        store.write(pings);
        if (late > 0) {
            lateHours.afterWrite(pings);
        }
        for (Ping ping : pings) {
            lastWritten.put(ping.vehicleId(), ping.timestampMillis());
        }
        return new IngestResult(pings.size(), unchanged, duplicates, withoutTime, future, late);
    }

    /** Vehicles whose latest time is remembered. */
    public synchronized int vehiclesTracked() {
        return lastWritten.size();
    }
}
