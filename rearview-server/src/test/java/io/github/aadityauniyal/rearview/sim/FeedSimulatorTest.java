package io.github.aadityauniyal.rearview.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.feed.FeedFormatException;
import io.github.aadityauniyal.rearview.feed.FeedParser;
import io.github.aadityauniyal.rearview.feed.FeedSnapshot;
import io.github.aadityauniyal.rearview.feed.VehiclePing;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FeedSimulatorTest {

    static final long DAY = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"));

    static StaticGtfs city() {
        return SyntheticCity.generate(7, 28.61, 77.21, 4, 12, 10, 6, 10);
    }

    private static SimulationOptions with(double gap, double duplicate, double missingTrip, double noFix,
            double skew) {
        return new SimulationOptions(42, DAY, 10, 3, gap, duplicate, missingTrip, noFix, skew, 120, 0.15);
    }

    private static FeedSnapshot parse(byte[] bytes) {
        try {
            return FeedParser.parse(bytes);
        } catch (FeedFormatException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void sameInputsGiveTheSameBytes() {
        FeedSimulator a = new FeedSimulator(city(), SimulationOptions.messy(1, DAY));
        FeedSimulator b = new FeedSimulator(city(), SimulationOptions.messy(1, DAY));
        FeedSimulator c = new FeedSimulator(city(), SimulationOptions.messy(2, DAY));
        long t = DAY + 8 * 3600;
        assertArrayEquals(a.snapshotAt(t), b.snapshotAt(t));
        assertFalse(java.util.Arrays.equals(a.snapshotAt(t), c.snapshotAt(t)));
        assertEquals(a.trueArrivals(), b.trueArrivals());
    }

    @Test
    void serviceDayCountsFromMidnightInTheAgencyZone() {
        assertEquals(LocalDate.of(2026, 3, 2).atStartOfDay(ZoneId.of("Asia/Kolkata")).toEpochSecond(), DAY);
    }

    @Test
    void aCleanFeedListsEveryRunningBusOnceWithItsTrip() {
        FeedSimulator sim = new FeedSimulator(city(), SimulationOptions.clean(3, DAY));
        assertEquals(0, sim.skippedTrips());
        long t = DAY + 8 * 3600 + 17;
        FeedSnapshot snapshot = parse(sim.snapshotAt(t));
        assertEquals(t, snapshot.headerTimestampSeconds());
        assertTrue(snapshot.pings().size() > 10, "buses running: " + snapshot.pings().size());
        Set<String> vehicles = new HashSet<>();
        for (VehiclePing ping : snapshot.pings()) {
            assertTrue(vehicles.add(ping.vehicleId()), "listed twice: " + ping.vehicleId());
            assertTrue(ping.hasTrip());
            assertTrue(ping.timestampSeconds() <= t && ping.timestampSeconds() > t - 10,
                    "report age " + (t - ping.timestampSeconds()));
            SimulatedPosition truth = sim.truePosition(ping.tripId(), ping.timestampSeconds()).orElseThrow();
            assertTrue(Geo.metres(truth.latitude(), truth.longitude(), ping.latitude(), ping.longitude()) < 2);
        }
        assertEquals(0, snapshot.badPosition() + snapshot.withoutPosition() + snapshot.withoutVehicleId());
    }

    @Test
    void aBusIsAtTheStopWhenItTrulyArrives() {
        StaticGtfs gtfs = city();
        FeedSimulator sim = new FeedSimulator(gtfs, SimulationOptions.messy(5, DAY));
        List<TrueArrival> arrivals = sim.trueArrivals();
        assertEquals(gtfs.stopTimes().values().stream().mapToInt(List::size).sum(), arrivals.size());
        for (int i = 0; i < arrivals.size(); i += 97) {
            TrueArrival arrival = arrivals.get(i);
            Stop stop = gtfs.stops().get(arrival.stopId());
            SimulatedPosition at = sim.truePosition(arrival.tripId(), arrival.arrivalSeconds()).orElseThrow();
            assertTrue(Geo.metres(stop.latitude(), stop.longitude(), at.latitude(), at.longitude()) < 1);
        }
    }

    @Test
    void aBusLeavesAfterItsDwellAndIsHalfwayAtTheMiddleOfTheRun() {
        StaticGtfs gtfs = city();
        FeedSimulator sim = new FeedSimulator(gtfs, SimulationOptions.messy(5, DAY));
        List<TrueArrival> arrivals = sim.trueArrivals().stream()
                .filter(a -> a.tripId().equals("R2-1-7")).toList();
        for (int i = 1; i + 1 < arrivals.size(); i++) {
            TrueArrival here = arrivals.get(i);
            TrueArrival next = arrivals.get(i + 1);
            long leaves = here.arrivalSeconds() + SyntheticCity.DWELL_SECONDS;
            Stop a = gtfs.stops().get(here.stopId());
            Stop b = gtfs.stops().get(next.stopId());
            SimulatedPosition stillThere = sim.truePosition(here.tripId(), leaves).orElseThrow();
            assertTrue(Geo.metres(a.latitude(), a.longitude(), stillThere.latitude(), stillThere.longitude()) < 1);
            assertEquals(0, stillThere.speed());
            long middle = (leaves + next.arrivalSeconds()) / 2;
            SimulatedPosition halfway = sim.truePosition(here.tripId(), middle).orElseThrow();
            double fromA = Geo.metres(a.latitude(), a.longitude(), halfway.latitude(), halfway.longitude());
            double toB = Geo.metres(b.latitude(), b.longitude(), halfway.latitude(), halfway.longitude());
            assertEquals(fromA, toB, 0.02 * (fromA + toB) + 1);
            assertTrue(halfway.speed() > 0);
        }
    }

    @Test
    void tripsRunLateOrEarlyAndStillReachStopsInOrder() {
        FeedSimulator sim = new FeedSimulator(city(), SimulationOptions.messy(5, DAY));
        Map<String, Long> lastArrival = new HashMap<>();
        Map<String, Integer> lastSequence = new HashMap<>();
        double totalLateness = 0;
        for (TrueArrival arrival : sim.trueArrivals()) {
            Long previous = lastArrival.put(arrival.tripId(), arrival.arrivalSeconds());
            Integer sequence = lastSequence.put(arrival.tripId(), arrival.sequence());
            if (previous != null) {
                assertTrue(arrival.arrivalSeconds() > previous);
                assertTrue(arrival.sequence() > sequence);
            }
            totalLateness += Math.abs(arrival.arrivalSeconds() - arrival.scheduledSeconds());
        }
        assertTrue(totalLateness / sim.trueArrivals().size() > 30, "buses should not run exactly to time");
    }

    @Test
    void vehiclesAreReusedAndNeverRunTwoTripsAtOnce() {
        FeedSimulator sim = new FeedSimulator(city(), SimulationOptions.messy(9, DAY));
        Map<String, Long> tripsPerRoute = new HashMap<>();
        city().trips().values().forEach(trip -> tripsPerRoute.merge(trip.routeId(), 1L, Long::sum));
        long trips = tripsPerRoute.values().stream().mapToLong(Long::longValue).sum();
        assertTrue(sim.vehicles() < trips / 2, sim.vehicles() + " vehicles for " + trips + " trips");
        for (long t = sim.firstDeparture(); t <= sim.lastArrival(); t += 60) {
            FeedSnapshot snapshot = parse(sim.snapshotAt(t));
            Set<String> seen = new HashSet<>();
            for (VehiclePing ping : snapshot.pings()) {
                seen.add(ping.vehicleId());
            }
            // Duplicates repeat a vehicle; distinct vehicles are what must not exceed the fleet.
            assertTrue(seen.size() <= sim.vehicles());
        }
    }

    /** Distinct reports over two hours, read once per second as a fast poller would. */
    private static Map<String, Set<Long>> reports(FeedSimulator sim) {
        Map<String, Set<Long>> reports = new HashMap<>();
        for (long t = DAY + 7 * 3600; t < DAY + 9 * 3600; t++) {
            for (VehiclePing ping : parse(sim.snapshotAt(t)).pings()) {
                reports.computeIfAbsent(ping.vehicleId(), k -> new HashSet<>()).add(ping.timestampSeconds());
            }
        }
        return reports;
    }

    @Test
    void lostReportsMatchTheGapRate() {
        long all = reports(new FeedSimulator(city(), with(0, 0, 0, 0, 0))).values().stream()
                .mapToLong(Set::size).sum();
        long kept = reports(new FeedSimulator(city(), with(0.2, 0, 0, 0, 0))).values().stream()
                .mapToLong(Set::size).sum();
        double lost = 1 - (double) kept / all;
        assertEquals(0.2, lost, 0.03, "lost " + lost + " of " + all);
    }

    @Test
    void duplicatesMissingTripsAndNoFixMatchTheirRates() {
        FeedSimulator sim = new FeedSimulator(city(), with(0, 0.1, 0.3, 0.05, 0));
        long entities = 0;
        long duplicates = 0;
        long noFix = 0;
        Set<String> withTrip = new HashSet<>();
        Set<String> vehicles = new HashSet<>();
        for (long t = DAY + 6 * 3600; t < DAY + 10 * 3600; t += 7) {
            FeedSnapshot snapshot = parse(sim.snapshotAt(t));
            entities += snapshot.entities();
            noFix += snapshot.badPosition();
            Set<String> seen = new HashSet<>();
            for (VehiclePing ping : snapshot.pings()) {
                if (!seen.add(ping.vehicleId())) {
                    duplicates++;
                }
                vehicles.add(ping.vehicleId());
                if (ping.hasTrip()) {
                    withTrip.add(ping.vehicleId());
                }
            }
        }
        long listed = entities - duplicates;
        assertEquals(0.1, (double) duplicates / listed, 0.03);
        assertEquals(0.05, (double) noFix / entities, 0.02);
        assertEquals(0.7, (double) withTrip.size() / vehicles.size(), 0.12);
    }

    @Test
    void skewedClocksReportTimesAheadOfTheSnapshot() {
        FeedSimulator straight = new FeedSimulator(city(), with(0, 0, 0, 0, 0));
        FeedSimulator skewed = new FeedSimulator(city(), with(0, 0, 0, 0, 60));
        long t = DAY + 8 * 3600;
        assertTrue(parse(straight.snapshotAt(t)).pings().stream().allMatch(p -> p.timestampSeconds() <= t));
        assertTrue(parse(skewed.snapshotAt(t)).pings().stream().anyMatch(p -> p.timestampSeconds() > t + 30));
    }

    @Test
    void nothingRunsOutsideServiceHours() {
        FeedSimulator sim = new FeedSimulator(city(), SimulationOptions.clean(1, DAY));
        assertTrue(parse(sim.snapshotAt(DAY + 3 * 3600)).pings().isEmpty());
        assertTrue(parse(sim.snapshotAt(sim.lastArrival() + 1)).pings().isEmpty());
        assertTrue(sim.truePosition("R1-0-1", DAY).isEmpty());
        assertTrue(sim.truePosition("no-such-trip", DAY + 8 * 3600).isEmpty());
    }
}
