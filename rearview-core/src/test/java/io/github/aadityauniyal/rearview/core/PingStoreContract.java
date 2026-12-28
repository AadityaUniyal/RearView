package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * What every {@link PingStore} must do. Each store's test extends this and says how to open it; the same tests
 * then run on all of them, and the random workload compares each against {@link MemoryPingStore}.
 */
public abstract class PingStoreContract {

    /** Opens the store under test, over the same data each time it is called in one test. */
    protected abstract PingStore open() throws IOException;

    /** Whether data survives closing and opening again. */
    protected boolean persistent() {
        return true;
    }

    protected static Ping ping(int feed, String vehicle, long time, String route) {
        return Ping.of(feed, vehicle, time, 28.6 + time % 1000 / 1e5, 77.2, 90, 5, route,
                route.isEmpty() ? "" : route + "-trip", time + 2000, false);
    }

    /** Sorted by time, then vehicle, so results whose ties come in any order can be compared. */
    protected static List<Ping> sorted(List<Ping> pings) {
        List<Ping> copy = new ArrayList<>(pings);
        copy.sort(Comparator.comparingLong(Ping::timestampMillis).thenComparing(Ping::vehicleId));
        return copy;
    }

    @Test
    public void readsAVehicleTrackInOrderWithinHalfOpenRanges() throws IOException {
        try (PingStore store = open()) {
            store.write(List.of(ping(1, "a", 3000, "R"), ping(1, "a", 1000, "R"), ping(1, "a", 2000, "")));
            store.write(List.of(ping(1, "b", 1500, "R"), ping(1, "ab", 1500, "R"), ping(2, "a", 1500, "R")));
            List<Ping> track = store.vehicleTrack(1, "a", 1000, 3000, 100);
            assertEquals(List.of(ping(1, "a", 1000, "R"), ping(1, "a", 2000, "")), track);
            assertEquals(List.of(ping(1, "a", 1000, "R")), store.vehicleTrack(1, "a", 0, 5000, 1));
            assertEquals(List.of(), store.vehicleTrack(1, "a", 3001, 5000, 100));
            assertEquals(List.of(), store.vehicleTrack(1, "a", 3000, 3000, 100));
            assertEquals(List.of(), store.vehicleTrack(1, "nobody", 0, Long.MAX_VALUE, 100));
            assertEquals(3, store.vehicleTrack(1, "a", 0, Long.MAX_VALUE, 100).size());
        }
    }

    @Test
    public void readsARouteAcrossVehiclesButNotOtherRoutesOrFeeds() throws IOException {
        try (PingStore store = open()) {
            store.write(List.of(ping(1, "a", 1000, "R"), ping(1, "b", 1500, "R"), ping(1, "c", 1200, "S"),
                    ping(1, "d", 1300, ""), ping(2, "e", 1100, "R"), ping(1, "a", 2500, "R")));
            assertEquals(List.of(ping(1, "a", 1000, "R"), ping(1, "b", 1500, "R")),
                    store.routePings(1, "R", 0, 2000, 100));
            assertEquals(List.of(ping(1, "a", 1000, "R")), store.routePings(1, "R", 0, 2000, 1));
            assertEquals(List.of(ping(2, "e", 1100, "R")), store.routePings(2, "R", 0, 9000, 100));
            // Pings that name no route are found under the empty route id.
            assertEquals(List.of(ping(1, "d", 1300, "")), store.routePings(1, "", 0, 9000, 100));
        }
    }

    @Test
    public void rewritingAPingReplacesItAndMovesItsRoute() throws IOException {
        try (PingStore store = open()) {
            store.write(List.of(ping(1, "a", 1000, "R")));
            store.write(List.of(ping(1, "a", 1000, "R")));
            assertEquals(1, store.vehicleTrack(1, "a", 0, 9000, 100).size());
            store.write(List.of(ping(1, "a", 1000, "S")));
            assertEquals(List.of(ping(1, "a", 1000, "S")), store.vehicleTrack(1, "a", 0, 9000, 100));
            assertEquals(List.of(), store.routePings(1, "R", 0, 9000, 100));
            assertEquals(List.of(ping(1, "a", 1000, "S")), store.routePings(1, "S", 0, 9000, 100));
            store.write(List.of(ping(1, "a", 1000, "")));
            assertEquals(List.of(), store.routePings(1, "S", 0, 9000, 100));
            assertEquals(List.of(ping(1, "a", 1000, "")), store.routePings(1, "", 0, 9000, 100));
            store.write(List.of(ping(1, "a", 1000, "R")));
            assertEquals(List.of(), store.routePings(1, "", 0, 9000, 100));
            assertEquals(List.of(ping(1, "a", 1000, "R")), store.routePings(1, "R", 0, 9000, 100));
        }
    }

    @Test
    public void anEmptyWriteIsAllowed() throws IOException {
        try (PingStore store = open()) {
            store.write(List.of());
            assertEquals(List.of(), store.vehicleTrack(1, "a", 0, 9000, 100));
        }
    }

    @Test
    public void writesSurviveClosingAndOpening() throws IOException {
        if (!persistent()) {
            return;
        }
        try (PingStore store = open()) {
            store.write(List.of(ping(9, "a", 1000, "R"), ping(9, "b", 2000, "R")));
            store.sync();
        }
        try (PingStore store = open()) {
            assertEquals(2, store.routePings(9, "R", 0, 9000, 100).size());
            assertEquals(List.of(ping(9, "b", 2000, "R")), store.vehicleTrack(9, "b", 0, 9000, 100));
        }
    }

    @Test
    public void matchesTheReferenceStoreUnderARandomWorkload() throws IOException {
        Random random = new Random(20_261_228);
        MemoryPingStore reference = new MemoryPingStore();
        String[] vehicles = {"a", "b", "ab", "b1", "बस"};
        String[] routes = {"", "R", "S", "R1"};
        try (PingStore store = open()) {
            for (int step = 0; step < 400; step++) {
                List<Ping> batch = new ArrayList<>();
                int size = random.nextInt(6);
                for (int i = 0; i < size; i++) {
                    batch.add(ping(1 + random.nextInt(2), vehicles[random.nextInt(vehicles.length)],
                            random.nextInt(200) * 500L, routes[random.nextInt(routes.length)]));
                }
                store.write(batch);
                reference.write(batch);
                int feed = 1 + random.nextInt(2);
                long from = random.nextInt(120) * 500L;
                long to = from + random.nextInt(80) * 500L;
                String vehicle = vehicles[random.nextInt(vehicles.length)];
                String route = routes[random.nextInt(routes.length)];
                assertEquals(reference.vehicleTrack(feed, vehicle, from, to, 1000),
                        store.vehicleTrack(feed, vehicle, from, to, 1000), "step " + step);
                assertEquals(sorted(reference.routePings(feed, route, from, to, 1000)),
                        sorted(store.routePings(feed, route, from, to, 1000)), "step " + step);
            }
            assertTrue(reference.vehicleTrack(1, "a", 0, Long.MAX_VALUE, 10_000).size() > 10);
        }
    }
}
