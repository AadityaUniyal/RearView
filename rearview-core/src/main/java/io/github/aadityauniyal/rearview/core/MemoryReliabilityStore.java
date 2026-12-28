package io.github.aadityauniyal.rearview.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Arrivals and summaries in memory: the reference behaviour other stores are tested against. Replacing an hour is
 * plain here, removing everything in it, which is what the persistent stores must match.
 */
public final class MemoryReliabilityStore implements ReliabilityStore {

    private final List<StopArrival> arrivals = new ArrayList<>();
    private final List<HourlySummary> summaries = new ArrayList<>();
    private final Map<Integer, Long> watermarks = new HashMap<>();
    private final Map<Integer, Long> snapshots = new HashMap<>();
    private final Map<Integer, SortedMap<Long, Long>> late = new HashMap<>();
    private long nextMark = 1;

    @Override
    public synchronized void finishHour(int feed, long hourStartMillis, List<StopArrival> hourArrivals,
            List<HourlySummary> hourSummaries, OptionalLong lateMark) {
        ReliabilityStore.checkHour(feed, hourStartMillis, hourArrivals, hourSummaries);
        SortedMap<Long, Long> marks = late.getOrDefault(feed, new TreeMap<>());
        if (lateMark.isPresent() && Long.valueOf(lateMark.getAsLong()).equals(marks.get(hourStartMillis))) {
            marks.remove(hourStartMillis);
        }
        long end = hourStartMillis + HourlySummary.HOUR_MILLIS;
        arrivals.removeIf(a -> a.feed() == feed && a.arrivalMillis() >= hourStartMillis && a.arrivalMillis() < end);
        summaries.removeIf(s -> s.feed() == feed && s.hourStartMillis() == hourStartMillis);
        // Like a key, an arrival is one per route, stop, time and vehicle, and a summary one per hour and group.
        for (StopArrival arrival : hourArrivals) {
            arrivals.removeIf(a -> a.feed() == feed && a.routeId().equals(arrival.routeId())
                    && a.stopId().equals(arrival.stopId()) && a.arrivalMillis() == arrival.arrivalMillis()
                    && a.vehicleId().equals(arrival.vehicleId()));
            arrivals.add(arrival);
        }
        for (HourlySummary summary : hourSummaries) {
            summaries.removeIf(s -> s.feed() == feed && s.routeId().equals(summary.routeId())
                    && s.stopId().equals(summary.stopId()) && s.hourStartMillis() == summary.hourStartMillis()
                    && s.directionId() == summary.directionId());
            summaries.add(summary);
        }
        watermarks.merge(feed, end, Math::max);
    }

    @Override
    public synchronized List<StopArrival> arrivals(int feed, String routeId, String stopId, long fromMillis,
            long toMillis) {
        return arrivals.stream().filter(a -> a.feed() == feed && a.routeId().equals(routeId)
                && a.stopId().equals(stopId) && a.arrivalMillis() >= fromMillis && a.arrivalMillis() < toMillis)
                .sorted(Comparator.comparingLong(StopArrival::arrivalMillis).thenComparing(StopArrival::vehicleId,
                        Comparator.comparing((String v) -> v.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                                java.util.Arrays::compareUnsigned)))
                .toList();
    }

    @Override
    public synchronized List<HourlySummary> summaries(int feed, String routeId, String stopId, long fromMillis,
            long toMillis) {
        return summaries.stream().filter(s -> s.feed() == feed && s.routeId().equals(routeId)
                && s.stopId().equals(stopId) && s.hourStartMillis() >= fromMillis && s.hourStartMillis() < toMillis)
                .sorted(Comparator.comparingLong(HourlySummary::hourStartMillis)
                        .thenComparingInt(s -> s.directionId() == Ping.NONE ? 2 : s.directionId()))
                .toList();
    }

    @Override
    public synchronized void markLate(int feed, Collection<Long> hourStarts) {
        for (long hour : hourStarts) {
            ReliabilityStore.checkHour(feed, hour, List.of(), List.of());
        }
        for (long hour : hourStarts) {
            late.computeIfAbsent(feed, k -> new TreeMap<>()).put(hour, nextMark++);
        }
    }

    @Override
    public synchronized SortedMap<Long, Long> lateHours(int feed) {
        return new TreeMap<>(late.getOrDefault(feed, new TreeMap<>()));
    }

    @Override
    public synchronized void snapshotStored(int feed, long fetchedAtMillis) {
        snapshots.put(feed, fetchedAtMillis);
    }

    @Override
    public synchronized OptionalLong lastSnapshot(int feed) {
        Long at = snapshots.get(feed);
        return at == null ? OptionalLong.empty() : OptionalLong.of(at);
    }

    @Override
    public synchronized OptionalLong watermark(int feed) {
        Long mark = watermarks.get(feed);
        return mark == null ? OptionalLong.empty() : OptionalLong.of(mark);
    }

    @Override
    public void close() {
    }
}
