package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.ServiceDay;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.sim.Geo;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TripMatcherTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final long DAY = ServiceDay.start(LocalDate.of(2026, 3, 2), DELHI).toEpochMilli();
    private static final double LAT = 28.6;
    private static final double LON = 77.2;

    private static double[] at(double east) {
        return Geo.offset(LAT, LON, east, 0);
    }

    /**
     * Route R runs A0 to A4, 400 m and 100 s apart, east at 08:00 and 08:10 and back west at 08:15. Route Q calls
     * at A1, A2 and A3 at the same times as R's 08:00 trip, as two routes sharing a stretch of road do.
     */
    private static StaticGtfs city() {
        Map<String, Stop> stops = new HashMap<>();
        for (int i = 0; i < 5; i++) {
            double[] p = at(400 * i);
            stops.put("A" + i, new Stop("A" + i, "Stop " + i, p[0], p[1]));
        }
        Map<String, Trip> trips = new HashMap<>();
        Map<String, List<StopTime>> times = new HashMap<>();
        trips.put("R-0800", new Trip("R-0800", "R", "DAILY", 0, "East"));
        times.put("R-0800", calls(8 * 3600, 0, 1, 2, 3, 4));
        trips.put("R-0810", new Trip("R-0810", "R", "DAILY", 0, "East"));
        times.put("R-0810", calls(8 * 3600 + 600, 0, 1, 2, 3, 4));
        trips.put("R-0815", new Trip("R-0815", "R", "DAILY", 1, "West"));
        times.put("R-0815", calls(8 * 3600 + 900, 4, 3, 2, 1, 0));
        trips.put("Q-0800", new Trip("Q-0800", "Q", "DAILY", 0, "East"));
        times.put("Q-0800", List.of(new StopTime("A1", 1, 8 * 3600 + 100, 8 * 3600 + 100),
                new StopTime("A2", 2, 8 * 3600 + 200, 8 * 3600 + 200),
                new StopTime("A3", 3, 8 * 3600 + 300, 8 * 3600 + 300)));
        return new StaticGtfs(Map.of("R", new Route("R", "1", "R", 3), "Q", new Route("Q", "2", "Q", 3)), stops,
                trips, times, Map.of()).withTimezone(DELHI);
    }

    private static List<StopTime> calls(int start, int... stops) {
        List<StopTime> out = new ArrayList<>();
        for (int i = 0; i < stops.length; i++) {
            out.add(new StopTime("A" + stops[i], i + 1, start + 100 * i, start + 100 * i));
        }
        return out;
    }

    private static Ping ping(String route, String trip, long secondsOfDay, double east) {
        double[] p = at(east);
        long t = DAY + secondsOfDay * 1000;
        return Ping.of(1, "BUS", t, p[0], p[1], 90, 4, route, trip, t, false);
    }

    /** A bus driving east from A0 to A4, at the given time of day plus 100 s a stop, a ping every 25 s. */
    private static List<Ping> east(String route, long start, int fromStop, int toStop) {
        List<Ping> out = new ArrayList<>();
        for (long s = 0; s <= 100L * (toStop - fromStop); s += 25) {
            out.add(ping(route, "", start + s, 400 * fromStop + 4 * s));
        }
        return out;
    }

    private static List<String> trips(List<Ping> pings) {
        return pings.stream().map(p -> p.tripId().isEmpty() ? "-" : p.routeId() + "/" + p.tripId()).distinct()
                .toList();
    }

    private final TripMatcher matcher = new TripMatcher(city(), ArrivalDetector.DEFAULT_RADIUS_METRES);

    @Test
    void aBusIsPutOnTheTripWhoseTimetableIsClosest() {
        // A minute late for the 08:10, eleven minutes late for the 08:00: both explain all five stops.
        List<Ping> track = east("", 8 * 3600 + 660, 0, 4);
        List<Ping> placed = matcher.assign(track);
        assertEquals(List.of("R/R-0810"), trips(placed));
        assertEquals(track.get(3).timestampMillis(), placed.get(3).timestampMillis());
        assertEquals(track.get(3).latitudeE6(), placed.get(3).latitudeE6());
    }

    @Test
    void aBusRunsTripsInTurnAndPingsBetweenThemStayUnplaced() {
        List<Ping> track = new ArrayList<>(east("", 8 * 3600, 0, 4));
        // Laid over at A4 for ten minutes, a long way off the road, then back west on time.
        track.add(ping("", "", 8 * 3600 + 700, 1600 + 300));
        for (long s = 0; s <= 400; s += 25) {
            track.add(ping("", "", 8 * 3600 + 900 + s, 1600 - 4 * s));
        }
        List<Ping> placed = matcher.assign(track);
        assertEquals(List.of("R/R-0800", "-", "R/R-0815"), trips(placed));
        // The detector reads arrivals at every stop of both trips from the placed pings.
        List<String> arrivals = new ArrivalDetector(city(), ArrivalDetector.DEFAULT_RADIUS_METRES)
                .detect(1, placed).stream().map(a -> a.tripId() + ":" + a.stopId()).toList();
        assertEquals(List.of("R-0800:A0", "R-0800:A1", "R-0800:A2", "R-0800:A3", "R-0800:A4", "R-0815:A4",
                "R-0815:A3", "R-0815:A2", "R-0815:A1", "R-0815:A0"), arrivals);
    }

    @Test
    void twoRoutesThatFitEquallyWellAreRefusedUnlessThePingsNameOne() {
        List<Ping> shared = east("", 8 * 3600 + 100, 1, 3);
        assertEquals(List.of("-"), trips(matcher.assign(shared)));
        assertEquals(List.of("Q/Q-0800"), trips(matcher.assign(east("Q", 8 * 3600 + 100, 1, 3))));
        // Seen beyond the shared stretch, only R explains all of it.
        assertEquals(List.of("R/R-0800"), trips(matcher.assign(east("", 8 * 3600, 0, 4))));
    }

    @Test
    void tooFewStopsTooLateOrNoTimeZoneLeavesTheBusUnplaced() {
        assertEquals(List.of("-"), trips(matcher.assign(east("", 8 * 3600 + 100, 1, 2))));
        long late = TripMatcher.LATEST_MILLIS / 1000 + 600 + 60;
        assertEquals(List.of("-"), trips(matcher.assign(east("", 8 * 3600 + late, 0, 4))));
        StaticGtfs noZone = new StaticGtfs(city().routes(), city().stops(), city().trips(), city().stopTimes(),
                Map.of());
        assertEquals(List.of("-"), trips(new TripMatcher(noZone, 50).assign(east("", 8 * 3600, 0, 4))));
        assertThrows(IllegalArgumentException.class, () -> new TripMatcher(city(), 0));
    }

    @Test
    void pingsThatNameATripAreLeftAlone() {
        List<Ping> track = new ArrayList<>(east("", 8 * 3600, 0, 4));
        track.set(2, ping("R", "R-0810", 8 * 3600 + 50, 200));
        List<Ping> placed = matcher.assign(track);
        assertEquals(track.get(2), placed.get(2));
        assertEquals("R-0800", placed.get(8).tripId());
    }
}
