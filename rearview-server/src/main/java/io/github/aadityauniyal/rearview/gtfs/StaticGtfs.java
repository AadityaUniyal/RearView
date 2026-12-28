package io.github.aadityauniyal.rearview.gtfs;

import java.util.List;
import java.util.Map;

/**
 * The parts of a static GTFS feed RearView uses: routes, stops, trips and each trip's stop times in sequence.
 *
 * <p>Real feeds have mistakes: a stop time naming a stop that does not exist, a trip on a missing route. Those
 * rows are skipped rather than failing the whole feed, and counted in {@code problems} by kind, so the admin sees
 * them in the feed's health report.
 */
public record StaticGtfs(
        Map<String, Route> routes,
        Map<String, Stop> stops,
        Map<String, Trip> trips,
        Map<String, List<StopTime>> stopTimes,
        Map<String, Integer> problems) {

    public StaticGtfs {
        routes = Map.copyOf(routes);
        stops = Map.copyOf(stops);
        trips = Map.copyOf(trips);
        stopTimes = Map.copyOf(stopTimes);
        problems = Map.copyOf(problems);
    }

    /** A trip's stop times in sequence order; empty for an unknown trip. */
    public List<StopTime> stopTimes(String tripId) {
        return stopTimes.getOrDefault(tripId, List.of());
    }
}
