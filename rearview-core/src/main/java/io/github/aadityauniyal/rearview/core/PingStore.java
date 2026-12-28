package io.github.aadityauniyal.rearview.core;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/**
 * Where pings are kept. RearView talks to storage only through this, so the same ingest and the same queries
 * run on Sediment, RocksDB and Postgres, and the benchmarks compare like with like.
 *
 * <p>A ping is identified by its feed, vehicle and timestamp. Writing a ping with the same identity again
 * replaces it. Time ranges are half-open, {@code [from, to)}, in ms since 1970.
 */
public interface PingStore extends Closeable {

    /**
     * Stores the pings of one snapshot as one atomic write: after a crash either all of them are there or none.
     * Each ping goes into both the vehicle space and the route index; a ping that names no route is indexed under
     * the empty route id, so pings of buses that give no route can still be found by time.
     */
    void write(List<Ping> pings) throws IOException;

    /** One vehicle's pings in a time range, oldest first, at most {@code limit}. */
    List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis, int limit)
            throws IOException;

    /**
     * Pings on one route in a time range, from every vehicle, oldest first, at most {@code limit}. Pings at the
     * same time come in no promised order. A ping that was rewritten onto another route is not returned. An empty
     * {@code routeId} returns the pings that name no route.
     */
    List<Ping> routePings(int feed, String routeId, long fromMillis, long toMillis, int limit) throws IOException;

    /** Makes every write so far durable. */
    void sync() throws IOException;
}
