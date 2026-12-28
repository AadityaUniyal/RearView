package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Random;
import java.util.SortedMap;
import org.junit.jupiter.api.Test;

/** What every {@link ReliabilityStore} must do, checked against {@link MemoryReliabilityStore}. */
public abstract class ReliabilityStoreContract {

    protected static final long H = HourlySummary.HOUR_MILLIS;
    static final String[] ROUTES = {"R", "S"};
    static final String[] STOPS = {"A", "B", "बस"};

    protected abstract ReliabilityStore open() throws IOException;

    protected boolean persistent() {
        return true;
    }

    static StopArrival arrival(String route, String stop, long time, String vehicle, int direction) {
        return new StopArrival(1, route, direction, stop, 4, route + "-" + vehicle, vehicle, time);
    }

    static HourlySummary summary(String route, String stop, long hour, int direction, int arrivals) {
        return new HourlySummary(1, route, direction, stop, hour, arrivals, WaitStats.EMPTY.plus(arrivals * 60L),
                arrivals % 2 == 0 ? Optional.empty() : Optional.of(WaitStats.EMPTY.plus(600)));
    }

    @Test
    public void keepsWhenEachFeedLastStoredASnapshot() throws IOException {
        try (ReliabilityStore store = open()) {
            assertEquals(OptionalLong.empty(), store.lastSnapshot(1));
            store.snapshotStored(1, 5_000);
            store.snapshotStored(1, 15_000);
            store.snapshotStored(2, 7_000);
            assertEquals(OptionalLong.of(15_000), store.lastSnapshot(1));
            assertEquals(OptionalLong.of(7_000), store.lastSnapshot(2));
            assertEquals(OptionalLong.empty(), store.watermark(1), "noting a snapshot finishes no hour");
        }
        if (persistent()) {
            try (ReliabilityStore store = open()) {
                assertEquals(OptionalLong.of(15_000), store.lastSnapshot(1));
            }
        }
    }

    /** Everything a store holds for feed 1 in the first ten hours, with ties in a fixed order. */
    static List<Object> state(ReliabilityStore store) throws IOException {
        List<Object> all = new ArrayList<>();
        for (String route : ROUTES) {
            for (String stop : STOPS) {
                List<StopArrival> arrivals = new ArrayList<>(store.arrivals(1, route, stop, 0, 10 * H));
                arrivals.sort(Comparator.comparingLong(StopArrival::arrivalMillis)
                        .thenComparing(StopArrival::vehicleId));
                all.add(arrivals);
                all.add(store.summaries(1, route, stop, 0, 10 * H));
            }
        }
        all.add(store.watermark(1));
        all.add(store.lateHours(1).keySet());
        return all;
    }

    static List<StopArrival> randomArrivals(Random random, long hour) {
        List<StopArrival> arrivals = new ArrayList<>();
        int n = random.nextInt(6);
        int[] directions = {0, 1, Ping.NONE};
        for (int i = 0; i < n; i++) {
            StopArrival a = arrival(ROUTES[random.nextInt(2)], STOPS[random.nextInt(3)],
                    hour + random.nextInt(4) * 900_000L, "v" + random.nextInt(4), directions[random.nextInt(3)]);
            arrivals.add(random.nextBoolean() ? a : new StopArrival(a.feed(), a.routeId(), a.directionId(),
                    a.stopId(), a.stopSequence(), a.tripId(), a.vehicleId(), a.arrivalMillis(), true));
        }
        return arrivals;
    }

    static List<HourlySummary> randomSummaries(Random random, long hour) {
        List<HourlySummary> summaries = new ArrayList<>();
        int n = random.nextInt(4);
        int[] directions = {0, 1, Ping.NONE};
        for (int i = 0; i < n; i++) {
            summaries.add(summary(ROUTES[random.nextInt(2)], STOPS[random.nextInt(3)], hour,
                    directions[random.nextInt(3)], random.nextInt(5)));
        }
        return summaries;
    }

    @Test
    public void keepsWhetherAnArrivalWasInterpolated() throws IOException {
        try (ReliabilityStore store = open()) {
            StopArrival seen = arrival("R", "A", 3 * H + 100, "a", 0);
            StopArrival estimated = new StopArrival(1, "R", 0, "A", 5, "R-b", "b", 3 * H + 200, true);
            store.finishHour(1, 3 * H, List.of(seen, estimated), List.of());
            assertEquals(List.of(seen, estimated), store.arrivals(1, "R", "A", 0, 10 * H));
        }
    }

    @Test
    public void storesAnHourAndReadsItBackByStopAndRange() throws IOException {
        try (ReliabilityStore store = open()) {
            assertEquals(OptionalLong.empty(), store.watermark(1));
            List<StopArrival> arrivals = List.of(arrival("R", "A", 3 * H + 500, "b", 0),
                    arrival("R", "A", 3 * H + 100, "a", 0), arrival("R", "B", 3 * H + 200, "a", 0),
                    arrival("S", "A", 3 * H + 300, "c", 1));
            store.finishHour(1, 3 * H, arrivals, List.of(summary("R", "A", 3 * H, 1, 3),
                    summary("R", "A", 3 * H, 0, 2), summary("R", "A", 3 * H, Ping.NONE, 1)));
            assertEquals(List.of(arrivals.get(1), arrivals.get(0)), store.arrivals(1, "R", "A", 0, 10 * H));
            assertEquals(List.of(arrivals.get(1)), store.arrivals(1, "R", "A", 3 * H + 100, 3 * H + 500));
            assertEquals(List.of(), store.arrivals(1, "R", "A", 3 * H + 501, 4 * H));
            assertEquals(List.of(), store.arrivals(2, "R", "A", 0, 10 * H));
            assertEquals(List.of(0, 1, Ping.NONE), store.summaries(1, "R", "A", 3 * H, 4 * H).stream()
                    .map(HourlySummary::directionId).toList());
            assertEquals(List.of(), store.summaries(1, "R", "A", 3 * H + 1, 10 * H));
            assertEquals(List.of(), store.summaries(1, "R", "A", 0, 3 * H));
            assertEquals(summary("R", "A", 3 * H, 1, 3), store.summaries(1, "R", "A", 0, 10 * H).get(1));
            assertEquals(OptionalLong.of(4 * H), store.watermark(1));
            assertEquals(OptionalLong.empty(), store.watermark(2));
        }
    }

    @Test
    public void finishingAnHourAgainReplacesItAndOnlyIt() throws IOException {
        try (ReliabilityStore store = open()) {
            store.finishHour(1, 2 * H, List.of(arrival("R", "A", 2 * H + 10, "a", 0)),
                    List.of(summary("R", "A", 2 * H, 0, 1)));
            store.finishHour(1, 3 * H, List.of(arrival("R", "A", 3 * H + 10, "a", 0),
                    arrival("R", "B", 3 * H + 10, "a", 0)), List.of(summary("R", "B", 3 * H, 0, 1)));
            store.finishHour(1, 4 * H, List.of(arrival("R", "A", 4 * H, "a", 0)), List.of());
            // A late ping moved the bus's arrival at A earlier, and B is no longer seen.
            store.finishHour(1, 3 * H, List.of(arrival("R", "A", 3 * H + 5, "a", 0)),
                    List.of(summary("R", "A", 3 * H, 0, 1)));
            assertEquals(List.of(2 * H + 10, 3 * H + 5, 4 * H), store.arrivals(1, "R", "A", 0, 10 * H).stream()
                    .map(StopArrival::arrivalMillis).toList());
            assertEquals(List.of(), store.arrivals(1, "R", "B", 0, 10 * H));
            assertEquals(List.of(), store.summaries(1, "R", "B", 0, 10 * H));
            assertEquals(2, store.summaries(1, "R", "A", 0, 10 * H).size());
            assertEquals(OptionalLong.of(5 * H), store.watermark(1), "an earlier hour does not move it back");
            store.finishHour(1, 3 * H, List.of(), List.of());
            assertEquals(List.of(2 * H + 10, 4 * H), store.arrivals(1, "R", "A", 0, 10 * H).stream()
                    .map(StopArrival::arrivalMillis).toList());
        }
    }

    @Test
    public void anHourHoldsOnlyItsOwnArrivalsAndSummaries() throws IOException {
        try (ReliabilityStore store = open()) {
            assertThrows(IllegalArgumentException.class, () -> store.finishHour(1, 3 * H,
                    List.of(arrival("R", "A", 4 * H, "a", 0)), List.of()));
            assertThrows(IllegalArgumentException.class, () -> store.finishHour(1, 3 * H, List.of(),
                    List.of(summary("R", "A", 2 * H, 0, 1))));
            assertThrows(IllegalArgumentException.class, () -> store.finishHour(2, 3 * H,
                    List.of(arrival("R", "A", 3 * H, "a", 0)), List.of()));
            assertThrows(IllegalArgumentException.class, () -> store.finishHour(1, 3 * H + 1, List.of(),
                    List.of()));
            assertEquals(OptionalLong.empty(), store.watermark(1));
        }
    }

    @Test
    public void hoursMayStartOnAnyQuarterHourAsLocalHoursDo() throws IOException {
        long india = 3 * H + 30 * 60_000; // 09:00 IST is 03:30 UTC
        try (ReliabilityStore store = open()) {
            store.finishHour(1, india, List.of(arrival("R", "A", india + H - 1, "a", 0)),
                    List.of(summary("R", "A", india, 0, 1)));
            assertEquals(1, store.summaries(1, "R", "A", india, india + 1).size());
            assertEquals(0, store.summaries(1, "R", "A", india + 1, 10 * H).size());
            assertEquals(1, store.summaries(1, "R", "A", 3 * H, 4 * H).size());
            assertEquals(OptionalLong.of(india + H), store.watermark(1));
            assertThrows(IllegalArgumentException.class, () -> store.finishHour(1, india + 60_000, List.of(),
                    List.of()));
        }
    }

    @Test
    public void aLateMarkIsClearedOnlyByTheRecomputationThatSawIt() throws IOException {
        try (ReliabilityStore store = open()) {
            assertEquals(Map.of(), store.lateHours(1));
            store.markLate(1, List.of(4 * H, 2 * H));
            SortedMap<Long, Long> marks = store.lateHours(1);
            assertEquals(List.of(2 * H, 4 * H), new ArrayList<>(marks.keySet()));
            assertEquals(Map.of(), store.lateHours(2));

            store.finishHour(1, 2 * H, List.of(), List.of());
            assertEquals(marks, store.lateHours(1), "finishing without the mark leaves it");
            store.finishHour(1, 2 * H, List.of(), List.of(), OptionalLong.of(marks.get(2 * H)));
            assertEquals(List.of(4 * H), new ArrayList<>(store.lateHours(1).keySet()));

            // More late pings for 04:00 while it was being recomputed: the old value no longer clears it.
            store.markLate(1, List.of(4 * H));
            long fresh = store.lateHours(1).get(4 * H);
            assertTrue(fresh != marks.get(4 * H));
            store.finishHour(1, 4 * H, List.of(), List.of(), OptionalLong.of(marks.get(4 * H)));
            assertEquals(List.of(4 * H), new ArrayList<>(store.lateHours(1).keySet()));
            store.finishHour(1, 4 * H, List.of(), List.of(), OptionalLong.of(fresh));
            assertEquals(Map.of(), store.lateHours(1));
            assertThrows(IllegalArgumentException.class, () -> store.markLate(1, List.of(H + 1)));
        }
    }

    @Test
    public void survivesClosingAndOpening() throws IOException {
        if (!persistent()) {
            return;
        }
        List<Object> before;
        try (ReliabilityStore store = open()) {
            store.finishHour(1, 0, List.of(arrival("R", "A", 10, "a", 1)), List.of(summary("R", "A", 0, 1, 1)));
            store.markLate(1, List.of(0L));
            before = state(store);
        }
        try (ReliabilityStore store = open()) {
            assertEquals(before, state(store));
        }
    }

    @Test
    public void matchesTheReferenceStoreWhileHoursAreRewritten() throws IOException {
        Random random = new Random(20_261_228);
        MemoryReliabilityStore reference = new MemoryReliabilityStore();
        try (ReliabilityStore store = open()) {
            for (int step = 0; step < 300; step++) {
                long hour = random.nextInt(8) * H;
                List<StopArrival> arrivals = randomArrivals(random, hour);
                List<HourlySummary> summaries = randomSummaries(random, hour);
                store.finishHour(1, hour, arrivals, summaries);
                reference.finishHour(1, hour, arrivals, summaries);
                assertEquals(state(reference), state(store), "step " + step);
            }
        }
    }
}
