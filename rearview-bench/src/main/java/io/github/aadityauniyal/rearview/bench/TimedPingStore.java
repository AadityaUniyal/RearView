package io.github.aadityauniyal.rearview.bench;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Times every write a store is given, and notes which vehicles, routes and times were written, so the queries that
 * follow ask about data that is there. Reads pass straight through.
 */
public final class TimedPingStore implements PingStore {

    private final PingStore store;
    private final Latencies writes = new Latencies();
    private final Set<String> vehicles = new LinkedHashSet<>();
    private final Set<String> routes = new LinkedHashSet<>();
    private long pings;
    private long firstMillis = Long.MAX_VALUE;
    private long lastMillis = Long.MIN_VALUE;

    public TimedPingStore(PingStore store) {
        this.store = store;
    }

    @Override
    public void write(List<Ping> batch) throws IOException {
        long start = System.nanoTime();
        store.write(batch);
        writes.add(System.nanoTime() - start);
        synchronized (this) {
            pings += batch.size();
            for (Ping ping : batch) {
                vehicles.add(ping.vehicleId());
                if (!ping.routeId().isEmpty()) {
                    routes.add(ping.routeId());
                }
                firstMillis = Math.min(firstMillis, ping.timestampMillis());
                lastMillis = Math.max(lastMillis, ping.timestampMillis());
            }
        }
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

    /** Each write's time, one per snapshot. */
    public Latencies writes() {
        return writes;
    }

    public synchronized long pings() {
        return pings;
    }

    public synchronized List<String> vehicles() {
        return new ArrayList<>(vehicles);
    }

    public synchronized List<String> routes() {
        return new ArrayList<>(routes);
    }

    /** The oldest ping time written; {@link Long#MAX_VALUE} before any. */
    public synchronized long firstMillis() {
        return firstMillis;
    }

    /** The newest ping time written; {@link Long#MIN_VALUE} before any. */
    public synchronized long lastMillis() {
        return lastMillis;
    }
}
