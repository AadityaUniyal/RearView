package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulatedDays;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LiveReliabilityTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final int FEED = 4;
    private static final StaticGtfs CITY = SyntheticCity.generate(5, 28.61, 77.21, 2, 6, 15, 6, 18)
            .withTimezone(DELHI);
    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);
    private static final long HOUR = HourlySummary.HOUR_MILLIS;

    private final MemoryPingStore pings = new MemoryPingStore();
    private final MemoryReliabilityStore store = new MemoryReliabilityStore();
    private final FeedSimulator simulator = new SimulatedDays(CITY, 1).day(DAY);
    private final MovingClock clock = new MovingClock();

    /** A clock the test moves by hand. */
    static final class MovingClock extends Clock {
        long millis;

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private static long at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(DELHI).toInstant().toEpochMilli();
    }

    /** A server that polls the feed from one time to another, every ten seconds, summarizing every minute. */
    private LiveReliability serve(long from, long to) throws IOException {
        clock.millis = from;
        LiveReliability figures = new LiveReliability(FEED, pings, store, () -> CITY, clock);
        figures.start();
        Ingester ingester = new Ingester(pings, FEED, figures.lateHours());
        for (long t = from; t <= to; t += 10_000) {
            clock.millis = t;
            ingester.ingest(Instant.ofEpochMilli(t), simulator.snapshotAt(t / 1000));
            figures.snapshotStored(Instant.ofEpochMilli(t));
            if (t % 60_000 == 0) {
                figures.run();
            }
        }
        return figures;
    }

    /** Every summary of every route and stop in the hours starting in {@code [from, to)}. */
    private List<HourlySummary> summaries(long from, long to) throws IOException {
        List<HourlySummary> all = new ArrayList<>();
        for (String route : CITY.routes().keySet()) {
            for (String stop : CITY.stops().keySet()) {
                all.addAll(store.summaries(FEED, route, stop, from, to));
            }
        }
        return all;
    }

    @Test
    void hoursAreFinishedAsTheyFallDueAndMatchSummarizingAfterwards() throws IOException {
        serve(at(6, 10), at(10, 20));

        assertEquals(at(10, 0), store.watermark(FEED).getAsLong(), "every hour up to 10:00 is finished");
        assertTrue(summaries(at(6, 0), at(7, 0)).isEmpty(), "the hour polling began in is partial, so left out");
        List<HourlySummary> live = summaries(at(7, 0), at(10, 0));
        assertTrue(live.stream().anyMatch(h -> h.actual().headways() > 0), "figures from live polling");

        // The same pings summarized afterwards, in one go, give the same figures.
        MemoryReliabilityStore afterwards = new MemoryReliabilityStore();
        HourlySummarizer.withDefaults(FEED, pings, afterwards, () -> CITY).finishDueHours(
                Instant.ofEpochMilli(at(10, 20)), at(7, 0));
        List<HourlySummary> again = new ArrayList<>();
        for (String route : CITY.routes().keySet()) {
            for (String stop : CITY.stops().keySet()) {
                again.addAll(afterwards.summaries(FEED, route, stop, at(7, 0), at(10, 0)));
            }
        }
        assertEquals(again, live);
    }

    @Test
    void aGapInPollingIsNeverReadAsALongWait() throws IOException {
        serve(at(6, 10), at(10, 20));
        // The server is down from 10:20 to 11:30: shorter than the longest gap counted as a headway, so the first
        // bus after it would close a headway that opened before it.
        serve(at(11, 30), at(15, 20));
        LiveReliabilityTest uninterrupted = new LiveReliabilityTest();
        uninterrupted.serve(at(6, 10), at(15, 20));

        assertEquals(at(15, 0), store.watermark(FEED).getAsLong());
        // No wait after the gap is longer, and no stop has more headways, than with no gap at all.
        for (HourlySummary hour : summaries(at(10, 0), at(15, 0))) {
            HourlySummary same = uninterrupted.summaries(hour.hourStartMillis(), hour.hourStartMillis() + 1)
                    .stream().filter(h -> h.routeId().equals(hour.routeId()) && h.stopId().equals(hour.stopId())
                            && h.directionId() == hour.directionId())
                    .findFirst().orElseThrow(() -> new AssertionError("no such hour without the gap: " + hour));
            assertTrue(hour.actual().maxSeconds() <= same.actual().maxSeconds()
                    && hour.actual().headways() <= same.actual().headways(),
                    "after the gap " + hour + "\nwithout it " + same);
        }
        assertTrue(summaries(at(10, 0), at(12, 0)).isEmpty(),
                "10:00 to 12:00: the gap, the partial hour, and headways that would reach back across the gap");
        assertTrue(summaries(at(12, 0), at(15, 0)).stream().anyMatch(h -> h.actual().headways() > 0),
                "figures again from 12:00");
        assertEquals(uninterrupted.summaries(at(7, 0), at(10, 0)), summaries(at(7, 0), at(10, 0)),
                "the hours before the gap are kept as they were");
    }

    @Test
    void aQuickRestartLosesNoHours() throws IOException {
        serve(at(6, 10), at(10, 20));
        serve(at(10, 22), at(12, 20));

        assertEquals(at(12, 0), store.watermark(FEED).getAsLong());
        for (long hour = at(10, 0); hour < at(12, 0); hour += HOUR) {
            assertTrue(summaries(hour, hour + HOUR).stream().anyMatch(h -> h.actual().headways() > 0),
                    "figures for the hour starting " + Instant.ofEpochMilli(hour));
        }
    }

    @Test
    void latePingsMarkTheirHourAndTheNextRunSummarizesItAgain() throws IOException {
        LiveReliability figures = serve(at(6, 10), at(10, 20));
        Ping old = pings.routePings(FEED, CITY.routes().keySet().iterator().next(), at(8, 0), at(9, 0), 1).get(0);

        assertEquals(1, figures.lateHours().beforeWrite(List.of(old)));
        assertEquals(List.of(at(8, 0)), List.copyOf(store.lateHours(FEED).keySet()));
        figures.run();
        assertTrue(store.lateHours(FEED).isEmpty(), "the marked hour was summarized again");
    }
}
