package io.github.aadityauniyal.rearview.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A ping store held in a sorted map. It defines the behaviour every other store is tested against, and serves
 * tests that need a store but not a disk. Nothing survives closing it.
 */
public final class MemoryPingStore implements PingStore {

    private record Id(int feed, String vehicleId, long timeMillis) {
    }

    private static final Comparator<Id> ORDER = Comparator.comparingInt(Id::feed).thenComparing(Id::vehicleId)
            .thenComparingLong(Id::timeMillis);

    private final TreeMap<Id, Ping> pings = new TreeMap<>(ORDER);

    @Override
    public synchronized void write(List<Ping> batch) {
        for (Ping ping : batch) {
            pings.put(new Id(ping.feed(), ping.vehicleId(), ping.timestampMillis()), ping);
        }
    }

    @Override
    public synchronized List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis,
            int limit) {
        List<Ping> out = new ArrayList<>();
        if (fromMillis >= toMillis) {
            return out;
        }
        for (Ping ping : pings.subMap(new Id(feed, vehicleId, fromMillis), new Id(feed, vehicleId, toMillis))
                .values()) {
            if (out.size() == limit) {
                break;
            }
            out.add(ping);
        }
        return out;
    }

    @Override
    public synchronized List<Ping> routePings(int feed, String routeId, long fromMillis, long toMillis, int limit) {
        List<Ping> matching = new ArrayList<>();
        for (Map.Entry<Id, Ping> e : pings.entrySet()) {
            Ping ping = e.getValue();
            if (ping.feed() == feed && ping.routeId().equals(routeId) && !routeId.isEmpty()
                    && ping.timestampMillis() >= fromMillis && ping.timestampMillis() < toMillis) {
                matching.add(ping);
            }
        }
        matching.sort(Comparator.comparingLong(Ping::timestampMillis));
        return matching.size() > limit ? new ArrayList<>(matching.subList(0, limit)) : matching;
    }

    @Override
    public void sync() {
        // Nothing to make durable.
    }

    @Override
    public void close() {
        // Nothing to release.
    }
}
