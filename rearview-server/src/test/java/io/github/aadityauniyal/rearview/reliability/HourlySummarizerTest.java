package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.ServiceCalendar;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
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
}
