package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.Headway;
import io.github.aadityauniyal.rearview.core.Headways;
import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Wait figures for a span of time. A headway belongs to the span its later arrival falls in, for actual and
 * scheduled service alike, so both are measured over the same buses' gaps.
 */
public final class WaitCalculator {

    private final Optional<ScheduledArrivals> timetable;
    private final Duration maxGap;

    public WaitCalculator(StaticGtfs gtfs, Duration maxGap) {
        this.timetable = ScheduledArrivals.of(gtfs);
        this.maxGap = maxGap;
    }

    /** The longest gap counted as a headway; arrivals this far before a span are needed to measure it. */
    public Duration maxGap() {
        return maxGap;
    }

    /** Whether excess wait can be computed for this feed. */
    public boolean hasTimetable() {
        return timetable.isPresent();
    }

    /** What the timetable serves in a span; empty without a usable timetable. */
    public List<ScheduledArrivals.Group> servedBetween(long fromMillis, long toMillis) {
        return timetable.map(t -> t.servedBetween(fromMillis, toMillis)).orElse(List.of());
    }

    /**
     * The wait over {@code [fromMillis, toMillis)} at one stop for one route and direction. {@code arrivals}
     * must hold every arrival there from {@code fromMillis - maxGap} on; others are ignored.
     */
    public WaitFigures figures(int feed, String routeId, int directionId, String stopId, long fromMillis,
            long toMillis, List<StopArrival> arrivals) {
        List<StopArrival> here = arrivals.stream().filter(a -> a.feed() == feed && a.routeId().equals(routeId)
                && a.directionId() == directionId && a.stopId().equals(stopId)).toList();
        WaitStats actual = closingIn(here, fromMillis, toMillis);
        Optional<WaitStats> scheduled = timetable.map(t -> closingIn(t.between(feed, routeId, directionId, stopId,
                fromMillis - maxGap.toMillis(), toMillis), fromMillis, toMillis));
        return new WaitFigures(actual, scheduled);
    }

    private WaitStats closingIn(List<StopArrival> arrivals, long fromMillis, long toMillis) {
        List<Headway> headways = Headways.of(arrivals, maxGap).stream()
                .filter(h -> h.toMillis() >= fromMillis && h.toMillis() < toMillis).toList();
        return WaitStats.of(headways);
    }
}
