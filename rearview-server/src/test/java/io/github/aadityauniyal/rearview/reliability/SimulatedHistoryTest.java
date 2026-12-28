package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class SimulatedHistoryTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final int FEED = 3;
    private static final StaticGtfs CITY = SyntheticCity.generate(5, 28.61, 77.21, 2, 6, 15, 6, 9)
            .withTimezone(DELHI);

    private static long millis(LocalDate date, int hour) {
        return date.atTime(hour, 0).atZone(DELHI).toInstant().toEpochMilli();
    }

    @Test
    void runsEachDayThroughTheWholePipelineAndKeepsOnlyTheLastDaysPings() throws IOException {
        LocalDate last = LocalDate.of(2026, 12, 21);
        MemoryPingStore pings = new MemoryPingStore();
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        SimulatedHistory.Result result = SimulatedHistory.run(CITY, FEED, 2, last, 1, pings, store);

        assertEquals(2, result.days());
        assertTrue(result.pings() > 0);
        assertTrue(result.hours() > 0);
        assertTrue(store.watermark(FEED).getAsLong() > millis(last, 9), "the last day's hours are finished");

        String stop = CITY.stopTimes().get(CITY.trips().keySet().iterator().next()).get(2).stopId();
        String route = CITY.trips().get(CITY.trips().keySet().iterator().next()).routeId();
        for (LocalDate day : List.of(last.minusDays(1), last)) {
            List<HourlySummary> hours = store.summaries(FEED, route, stop, millis(day, 0), millis(day.plusDays(1), 0));
            assertFalse(hours.isEmpty(), "summaries for " + day);
            assertTrue(hours.stream().anyMatch(h -> h.actual().headways() > 0), "headways on " + day);
        }

        assertTrue(pings.routePings(FEED, route, millis(last.minusDays(1), 0), millis(last, 0), 1).isEmpty(),
                "the first day's pings are not kept");
        assertFalse(pings.routePings(FEED, route, millis(last, 0), millis(last.plusDays(1), 0), 1).isEmpty());
    }

    @Test
    void theSameSeedMakesTheSameHistory() throws IOException {
        LocalDate last = LocalDate.of(2026, 12, 21);
        MemoryReliabilityStore a = new MemoryReliabilityStore();
        MemoryReliabilityStore b = new MemoryReliabilityStore();
        SimulatedHistory.run(CITY, FEED, 1, last, 4, new MemoryPingStore(), a);
        SimulatedHistory.run(CITY, FEED, 1, last, 4, new MemoryPingStore(), b);
        String stop = CITY.stopTimes().values().iterator().next().get(1).stopId();
        for (String route : CITY.routes().keySet()) {
            assertEquals(a.summaries(FEED, route, stop, 0, Long.MAX_VALUE),
                    b.summaries(FEED, route, stop, 0, Long.MAX_VALUE));
        }
    }

    @Test
    void needsATimeZone() {
        StaticGtfs noZone = SyntheticCity.generate(5, 28.61, 77.21, 1, 4, 15, 6, 7);
        assertThrows(IllegalArgumentException.class, () -> SimulatedHistory.run(noZone, FEED, 1,
                LocalDate.of(2026, 12, 21), 1, new MemoryPingStore(), new MemoryReliabilityStore()));
    }
}
