package io.github.aadityauniyal.rearview.gtfs;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The parts of a static GTFS feed RearView uses: routes, stops, trips, each trip's stop times in sequence, the
 * days each service runs, and the agency's time zone, which GTFS times are local to.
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
        Map<String, Integer> problems,
        Optional<ZoneId> timezone,
        ServiceCalendar calendar) {

    /** A feed with no time zone and no calendar, so every service is taken to run every day. */
    public StaticGtfs(Map<String, Route> routes, Map<String, Stop> stops, Map<String, Trip> trips,
            Map<String, List<StopTime>> stopTimes, Map<String, Integer> problems) {
        this(routes, stops, trips, stopTimes, problems, Optional.empty(), ServiceCalendar.EVERY_DAY);
    }

    public StaticGtfs {
        routes = Map.copyOf(routes);
        stops = Map.copyOf(stops);
        trips = Map.copyOf(trips);
        stopTimes = Map.copyOf(stopTimes);
        problems = Map.copyOf(problems);
        java.util.Objects.requireNonNull(timezone, "timezone");
        java.util.Objects.requireNonNull(calendar, "calendar");
    }

    /** Whether a trip runs on a service date. An unknown trip does not. */
    public boolean runsOn(String tripId, LocalDate serviceDate) {
        Trip trip = trips.get(tripId);
        return trip != null && calendar.runsOn(trip.serviceId(), serviceDate);
    }

    /** A copy with another time zone, for feeds built in code such as the simulator's. */
    public StaticGtfs withTimezone(ZoneId zone) {
        return new StaticGtfs(routes, stops, trips, stopTimes, problems, Optional.of(zone), calendar);
    }

    /** A trip's stop times in sequence order; empty for an unknown trip. */
    public List<StopTime> stopTimes(String tripId) {
        return stopTimes.getOrDefault(tripId, List.of());
    }
}
