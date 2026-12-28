package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.ServiceCalendar;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.sim.Geo;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class HourlySummarizerTest {

    static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    static final LocalDate MONDAY = LocalDate.of(2026, 3, 2);
    static final long H = HourlySummary.HOUR_MILLIS;

    /** Route L: stops S0, S1, S2 400 m apart, 100 s apart, a trip every 10 minutes from 07:00 to 08:50. */
    static StaticGtfs city() {
        Map<String, Stop> stops = new HashMap<>();
        for (int i = 0; i < 3; i++) {
            double[] p = Geo.offset(28.6, 77.2, 400 * i, 0);
            stops.put("S" + i, new Stop("S" + i, "Stop " + i, p[0], p[1]));
        }
        Map<String, Trip> trips = new HashMap<>();
        Map<String, List<StopTime>> times = new HashMap<>();
        for (int k = 0; k < 12; k++) {
            int start = 7 * 3600 + k * 600;
            trips.put("L-" + k, new Trip("L-" + k, "L", "DAILY", 0, "East"));
            times.put("L-" + k, List.of(new StopTime("S0", 1, start, start), new StopTime("S1", 2, start + 100,
                    start + 100), new StopTime("S2", 3, start + 200, start + 200)));
        }
        ServiceCalendar.Builder calendar = ServiceCalendar.builder();
        calendar.weekly("DAILY", EnumSet.allOf(DayOfWeek.class), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        return new StaticGtfs(Map.of("L", new Route("L", "1", "Line", 3)), stops, trips, times, Map.of(),
                Optional.of(DELHI), calendar.build());
    }

    static long at(int hour, int minute) {
        return MONDAY.atTime(LocalTime.of(hour, minute)).atZone(DELHI).toInstant().toEpochMilli();
    }

    /** One ping at each stop of each trip, at its scheduled time plus the trip's delay. */
    static List<Ping> pings(StaticGtfs city, Map<Integer, Integer> delaySeconds) {
        List<Ping> out = new ArrayList<>();
        for (int k = 0; k < 12; k++) {
            for (StopTime time : city.stopTimes("L-" + k)) {
                Stop stop = city.stops().get(time.stopId());
                long t = at(0, 0) + (time.arrivalSeconds() + delaySeconds.getOrDefault(k, 0)) * 1000L;
                out.add(Ping.of(1, "BUS-" + k, t, stop.latitude(), stop.longitude(), 90, 5, "L", "L-" + k, t, false));
            }
        }
        return out;
    }

    static List<String> withoutTrips(List<StopArrival> arrivals) {
        return arrivals.stream().map(a -> a.vehicleId() + "@" + a.stopId() + "@" + a.arrivalMillis()).toList();
    }

    static HourlySummary find(MemoryReliabilityStore store, String stop, long hour) throws IOException {
        List<HourlySummary> found = store.summaries(1, "L", stop, hour, hour + H);
        assertEquals(1, found.size(), found.toString());
        return found.get(0);
    }

    @Test
    void anHourIsFinishedFifteenMinutesAfterItEnds() throws IOException {
        StaticGtfs city = city();
        MemoryPingStore pings = new MemoryPingStore();
        pings.write(pings(city, Map.of()));
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        HourlySummarizer summarizer = HourlySummarizer.withDefaults(1, pings, store, () -> city);
        assertEquals(List.of(), summarizer.finishDueHours(Instant.ofEpochMilli(at(8, 14)), at(7, 0)));
        assertEquals(OptionalLong.empty(), store.watermark(1));
        List<HourlySummarizer.Result> first = summarizer.finishDueHours(Instant.ofEpochMilli(at(8, 15)), at(7, 0));
        assertEquals(List.of(new HourlySummarizer.Result(at(7, 0), 18, 3)), first);
        assertEquals(OptionalLong.of(at(8, 0)), store.watermark(1));
        assertEquals(2, summarizer.finishDueHours(Instant.ofEpochMilli(at(10, 15)), at(7, 0)).size());
        assertEquals(OptionalLong.of(at(10, 0)), store.watermark(1));
    }

    @Test
    void onTimeServiceHasNoExcessWaitAndTheFirstHeadwayReachesBackAnHour() throws IOException {
        StaticGtfs city = city();
        MemoryPingStore pings = new MemoryPingStore();
        pings.write(pings(city, Map.of()));
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        HourlySummarizer.withDefaults(1, pings, store, () -> city).finishDueHours(
                Instant.ofEpochMilli(at(9, 15)), at(7, 0));
        HourlySummary eight = find(store, "S0", at(8, 0));
        assertEquals(6, eight.arrivals());
        // Six headways close at 08:00 to 08:50; the first opened at 07:50, in the hour before.
        assertEquals(new WaitStats(6, 3600, 2_160_000, 600), eight.actual());
        assertEquals(Optional.of(eight.actual()), eight.scheduled());
        HourlySummary seven = find(store, "S0", at(7, 0));
        assertEquals(5, seven.actual().headways(), "07:00 is the first bus of the day");
    }

    @Test
    void busesThatGiveNoTripArePlacedOnTheTimetableAndCountTheSame() throws IOException {
        StaticGtfs city = city();
        Map<Integer, Integer> delays = Map.of(3, 120, 7, 540);
        MemoryPingStore named = new MemoryPingStore();
        named.write(pings(city, delays));
        MemoryPingStore silent = new MemoryPingStore();
        silent.write(pings(city, delays).stream().map(p -> new Ping(p.feed(), p.vehicleId(), p.timestampMillis(),
                p.latitudeE6(), p.longitudeE6(), p.bearingCentidegrees(), p.speedCmPerSecond(),
                p.vehicleId().equals("BUS-5") ? "L" : "", "", p.receivedAtMillis(), p.timestampFromHeader()))
                .toList());
        MemoryReliabilityStore fromNamed = new MemoryReliabilityStore();
        MemoryReliabilityStore fromSilent = new MemoryReliabilityStore();
        HourlySummarizer.withDefaults(1, named, fromNamed, () -> city).finishDueHours(
                Instant.ofEpochMilli(at(9, 15)), at(7, 0));
        HourlySummarizer.withDefaults(1, silent, fromSilent, () -> city).finishDueHours(
                Instant.ofEpochMilli(at(9, 15)), at(7, 0));
        for (String stop : List.of("S0", "S1", "S2")) {
            assertEquals(withoutTrips(fromNamed.arrivals(1, "L", stop, 0, Long.MAX_VALUE)),
                    withoutTrips(fromSilent.arrivals(1, "L", stop, 0, Long.MAX_VALUE)));
            assertEquals(fromNamed.summaries(1, "L", stop, 0, Long.MAX_VALUE),
                    fromSilent.summaries(1, "L", stop, 0, Long.MAX_VALUE));
        }
        assertEquals(6, find(fromSilent, "S0", at(8, 0)).arrivals());
        // Nine minutes late, the 08:10 trip's bus is a minute from the 08:20's timetable and is put on that trip.
        // Its arrival times, and so every headway, are the same.
        assertEquals(List.of("L-8"), fromSilent.arrivals(1, "L", "S0", 0, Long.MAX_VALUE).stream()
                .filter(a -> a.vehicleId().equals("BUS-7")).map(StopArrival::tripId).toList());
    }

    @Test
    void bunchedBusesShowAsExcessWait() throws IOException {
        StaticGtfs city = city();
        MemoryPingStore pings = new MemoryPingStore();
        // The 08:10, 08:30 and 08:50 trips run nine minutes late, close behind the next ones.
        pings.write(pings(city, Map.of(7, 540, 9, 540, 11, 540)));
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        HourlySummarizer.withDefaults(1, pings, store, () -> city).finishDueHours(
                Instant.ofEpochMilli(at(9, 15)), at(7, 0));
        HourlySummary eight = find(store, "S0", at(8, 0));
        // Arrivals 08:00, 08:19, 08:20, 08:39, 08:40, 08:59 after 07:50.
        assertEquals(WaitStats.EMPTY.plus(600).plus(1140).plus(60).plus(1140).plus(60).plus(1140), eight.actual());
        double expected = 4_266_000 / 8280.0 - 300;
        assertEquals(expected, eight.actual().excessOver(eight.scheduled().orElseThrow()).getAsDouble(), 1e-9);
        assertTrue(expected > 200);
    }

    @Test
    void anHourWithScheduledBusesButNoneSeenIsKept() throws IOException {
        StaticGtfs city = city();
        MemoryPingStore pings = new MemoryPingStore();
        List<Ping> some = pings(city, Map.of()).stream().filter(p -> p.timestampMillis() < at(8, 0)).toList();
        pings.write(some);
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        HourlySummarizer.withDefaults(1, pings, store, () -> city).finishDueHours(
                Instant.ofEpochMilli(at(9, 15)), at(7, 0));
        HourlySummary eight = find(store, "S1", at(8, 0));
        assertEquals(0, eight.arrivals());
        assertEquals(WaitStats.EMPTY, eight.actual());
        assertEquals(OptionalDouble.of(300), eight.scheduled().orElseThrow().averageWaitSeconds());
    }

    @Test
    void latePingsGetTheirHourAndTheHoursAfterItSummarizedAgain() throws IOException {
        StaticGtfs city = city();
        MemoryPingStore pings = new MemoryPingStore();
        List<Ping> all = pings(city, Map.of());
        List<Ping> held = all.stream().filter(p -> p.vehicleId().equals("BUS-7")).toList(); // the 08:10 trip
        pings.write(all.stream().filter(p -> !held.contains(p)).toList());
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        HourlySummarizer summarizer = HourlySummarizer.withDefaults(1, pings, store, () -> city);
        summarizer.run(Instant.ofEpochMilli(at(11, 15)), at(7, 0));
        assertEquals(5, find(store, "S0", at(8, 0)).arrivals());
        assertEquals(List.of(), summarizer.recomputeLateHours());

        LateHourMarker marker = new LateHourMarker(1, store, summarizer::hourOf);
        Ingester ingester = new Ingester(pings, 1, marker);
        assertEquals(0, marker.beforeWrite(List.of(all.get(0)).stream()
                .map(p -> Ping.of(1, "X", at(11, 0), 28.6, 77.2, 0, 0, "L", "", 0, false)).toList()));
        assertEquals(3, marker.beforeWrite(held));
        pings.write(held);
        marker.afterWrite(held);
        assertEquals(List.of(at(8, 0)), new ArrayList<>(store.lateHours(1).keySet()));

        List<HourlySummarizer.Result> redone = summarizer.run(Instant.ofEpochMilli(at(11, 15)), at(7, 0));
        // 08:00, then 09:00 and 10:00, whose first headways and look-back read 08:00; 11:00 is not finished.
        assertEquals(List.of(at(8, 0), at(9, 0), at(10, 0)), redone.stream().map(HourlySummarizer.Result::hourStartMillis)
                .toList());
        assertEquals(6, find(store, "S0", at(8, 0)).arrivals());
        assertEquals(new WaitStats(6, 3600, 2_160_000, 600), find(store, "S0", at(8, 0)).actual());
        assertEquals(Map.of(), store.lateHours(1));
        assertEquals(OptionalLong.of(at(11, 0)), store.watermark(1));
        assertTrue(ingester.vehiclesTracked() == 0);
    }

    @Test
    void aPingThatLandsDuringTheRecomputationKeepsItsMark() throws IOException {
        StaticGtfs city = city();
        List<Ping> all = pings(city, Map.of());
        List<Ping> early = all.stream().filter(p -> p.vehicleId().equals("BUS-7")).toList();
        List<Ping> later = all.stream().filter(p -> p.vehicleId().equals("BUS-8")).toList();
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        HourlySummarizer[] summarizer = new HourlySummarizer[1];
        boolean[] armed = {false};
        MemoryPingStore memory = new MemoryPingStore();
        PingStore pings = new PingStore() {
            @Override
            public void write(List<Ping> batch) {
                memory.write(batch);
            }

            @Override
            public List<Ping> vehicleTrack(int feed, String vehicleId, long from, long to, int limit) {
                return memory.vehicleTrack(feed, vehicleId, from, to, limit);
            }

            @Override
            public void sync() {
            }

            @Override
            public void close() {
            }

            @Override
            public List<Ping> routePings(int feed, String routeId, long from, long to, int limit) {
                List<Ping> read = memory.routePings(feed, routeId, from, to, limit);
                if (armed[0] && routeId.equals("L")) {
                    // The 08:20 trip's pings arrive just after the recomputation has read the hour's route.
                    armed[0] = false;
                    try {
                        LateHourMarker marker = new LateHourMarker(1, store, summarizer[0]::hourOf);
                        marker.beforeWrite(later);
                        memory.write(later);
                        marker.afterWrite(later);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
                return read;
            }
        };
        pings.write(all.stream().filter(p -> !early.contains(p) && !later.contains(p)).toList());
        summarizer[0] = HourlySummarizer.withDefaults(1, pings, store, () -> city);
        summarizer[0].run(Instant.ofEpochMilli(at(9, 15)), at(7, 0));
        LateHourMarker marker = new LateHourMarker(1, store, summarizer[0]::hourOf);
        marker.beforeWrite(early);
        pings.write(early);
        marker.afterWrite(early);

        armed[0] = true;
        summarizer[0].recomputeLateHours();
        assertEquals(5, find(store, "S0", at(8, 0)).arrivals(), "the recomputation read the hour too early");
        assertEquals(List.of(at(8, 0)), new ArrayList<>(store.lateHours(1).keySet()), "so the mark stays");
        summarizer[0].recomputeLateHours();
        assertEquals(6, find(store, "S0", at(8, 0)).arrivals());
        assertEquals(Map.of(), store.lateHours(1));
    }
}
