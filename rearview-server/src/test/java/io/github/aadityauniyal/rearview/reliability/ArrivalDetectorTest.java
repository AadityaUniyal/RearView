package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.sim.Geo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ArrivalDetectorTest {

    private static final double LAT = 28.6;
    private static final double LON = 77.2;
    private static final long T0 = 1_772_000_000_000L;

    /** A point {@code east} metres east of the line's start and {@code north} metres north of it. */
    private static double[] at(double east, double north) {
        return Geo.offset(LAT, LON, east, north);
    }

    /**
     * Line L: five stops 400 m apart going east, 100 s apart in the timetable. Line B goes east along the same
     * road and comes back on the other side: B-S4 is 20 m across the road from B-S2.
     */
    private static StaticGtfs city() {
        Map<String, Stop> stops = new HashMap<>();
        Map<String, Trip> trips = new HashMap<>();
        Map<String, List<StopTime>> times = new HashMap<>();
        List<StopTime> line = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            double[] p = at(400 * i, 0);
            stops.put("S" + i, new Stop("S" + i, "Stop " + i, p[0], p[1]));
            line.add(new StopTime("S" + i, i + 1, 100 * i, 100 * i));
        }
        trips.put("L-1", new Trip("L-1", "L", "DAILY", 0, "East"));
        trips.put("L-2", new Trip("L-2", "L", "DAILY", 1, "East again"));
        times.put("L-1", line);
        times.put("L-2", line);
        double[][] back = {at(0, 0), at(400, 0), at(800, 0), at(400, 20), at(0, 20)};
        List<StopTime> loop = new ArrayList<>();
        for (int i = 0; i < back.length; i++) {
            stops.put("B-S" + i, new Stop("B-S" + i, "Back " + i, back[i][0], back[i][1]));
            loop.add(new StopTime("B-S" + i, i + 1, 100 * i, 100 * i));
        }
        trips.put("B-1", new Trip("B-1", "B", "DAILY", -1, "Back"));
        times.put("B-1", loop);
        return new StaticGtfs(Map.of("L", new Route("L", "1", "Line", 3), "B", new Route("B", "2", "Back", 3)),
                stops, trips, times, Map.of());
    }

    private static Ping ping(String trip, long seconds, double east, double north) {
        double[] p = at(east, north);
        String route = trip.isEmpty() ? "" : trip.substring(0, trip.indexOf('-'));
        return Ping.of(1, "BUS-1", T0 + seconds * 1000, p[0], p[1], 90, 4, route, trip, T0 + seconds * 1000, false);
    }

    private static List<String> stopsAndSeconds(List<StopArrival> arrivals) {
        return arrivals.stream().map(a -> a.stopId() + "@" + (a.arrivalMillis() - T0) / 1000).toList();
    }

    private final ArrivalDetector detector = new ArrivalDetector(city(), ArrivalDetector.DEFAULT_RADIUS_METRES);

    @Test
    void eachStopArrivesOnceAtTheFirstPingInsideTheRadius() {
        List<Ping> track = new ArrayList<>();
        for (int s = 0; s <= 400; s += 10) {
            track.add(ping("L-1", s, 4 * s + 15, 3));
        }
        List<StopArrival> arrivals = detector.detect(1, track);
        // Pings land 15 m past each stop's 40 m approach: 400 m is 100 s, the first ping within 50 m of S1 is
        // at 90 s (375 m from the start, 25 m before S1).
        assertEquals(List.of("S0@0", "S1@90", "S2@190", "S3@290", "S4@390"), stopsAndSeconds(arrivals));
        StopArrival first = arrivals.get(0);
        assertEquals(new StopArrival(1, "L", 0, "S0", 1, "L-1", "BUS-1", T0), first);
    }

    @Test
    void aDwellIsOneArrivalAndAMissedStopIsLeftOutNotGuessed() {
        List<Ping> track = List.of(ping("L-1", 0, 0, 0), ping("L-1", 10, 2, 0), ping("L-1", 20, 5, 0),
                ping("L-1", 100, 400, 0),
                ping("L-1", 250, 1000, 0), // passed S2 between pings
                ping("L-1", 300, 1200, 0));
        assertEquals(List.of("S0@0", "S1@100", "S3@300"), stopsAndSeconds(detector.detect(1, track)));
    }

    @Test
    void aStopAcrossTheRoadIsNotTakenBeforeTheBusCouldBeThere() {
        List<Ping> track = List.of(ping("B-1", 0, 0, 0), ping("B-1", 100, 405, 0), ping("B-1", 200, 800, 0),
                ping("B-1", 300, 400, 20), ping("B-1", 400, 0, 20));
        assertEquals(List.of("B-S0@0", "B-S1@100", "B-S2@200", "B-S3@300", "B-S4@400"),
                stopsAndSeconds(detector.detect(1, track)));
        // Still near the start ten seconds later, the bus is 11 m from B-S4, the stop across the road on the way
        // back. B-S4 is 400 s away in the timetable, so it cannot be the stop the bus is at.
        List<Ping> lingering = List.of(ping("B-1", 0, 0, 0), ping("B-1", 10, 5, 10), ping("B-1", 100, 405, 0));
        assertEquals(List.of("B-S0@0", "B-S1@100"), stopsAndSeconds(detector.detect(1, lingering)));
    }

    @Test
    void tripsChangeAndRepeatButPingsWithoutAKnownTripAreSkipped() {
        List<Ping> track = List.of(ping("L-1", 0, 0, 0), ping("", 50, 400, 0), ping("L-9", 60, 400, 0),
                ping("L-2", 70, 0, 0),
                ping("L-2", 170, 400, 0),
                // the same trip id on the next day starts again from the first stop
                ping("L-2", 86_400, 0, 0));
        List<StopArrival> arrivals = detector.detect(1, track);
        assertEquals(List.of("S0@0", "S0@70", "S1@170", "S0@86400"), stopsAndSeconds(arrivals));
        assertEquals(1, arrivals.get(1).directionId());
        assertEquals(List.of("L-1", "L-2", "L-2", "L-2"), arrivals.stream().map(StopArrival::tripId).toList());
    }

    @Test
    void aTripWithoutADirectionSaysSo() {
        List<StopArrival> arrivals = detector.detect(1, List.of(ping("B-1", 0, 0, 0)));
        assertEquals(Ping.NONE, arrivals.get(0).directionId());
        assertThrows(IllegalArgumentException.class, () -> new ArrivalDetector(city(), 0));
    }
}
