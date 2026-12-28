package io.github.aadityauniyal.rearview.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FeedHealthMeterTest {

    private static final long DAY = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"));
    private static final StaticGtfs CITY = SyntheticCity.generate(7, 28.61, 77.21, 4, 12, 10, 6, 10);

    /** Polls a simulated feed every few seconds for two morning hours, as the poller would. */
    private static FeedHealth measure(SimulationOptions options, int pollSeconds, Optional<StaticGtfs> gtfs) {
        FeedSimulator sim = new FeedSimulator(CITY, options);
        FeedHealthMeter meter = new FeedHealthMeter();
        for (long t = DAY + 7 * 3600; t < DAY + 9 * 3600; t += pollSeconds) {
            meter.add(Instant.ofEpochSecond(t), sim.snapshotAt(t));
        }
        return meter.result(gtfs);
    }

    private static SimulationOptions faults(double gap, double duplicate, double missingTrip, double noFix,
            double skew) {
        return new SimulationOptions(11, DAY, 10, 0, gap, duplicate, missingTrip, noFix, skew, 120, 0.15);
    }

    @Test
    void aCleanFeedLooksClean() {
        FeedHealth health = measure(SimulationOptions.clean(1, DAY), 1, Optional.of(CITY));
        assertEquals(7200, health.snapshots());
        assertEquals(0, health.unparseable());
        assertTrue(health.vehiclesMin() > 0 && health.vehiclesMax() >= health.vehiclesMedian());
        assertEquals(0.0, health.duplicateShare());
        assertEquals(1.0, health.tripShare());
        assertEquals(0.0, health.badPositionShare());
        assertEquals(10, health.reportIntervalMedian());
        assertEquals(10, health.reportIntervalP90());
        assertEquals(0, health.reportAgeMedian());
        assertEquals(health.liveTrips(), health.liveTripsInStaticGtfs());
        assertEquals(0.0, health.futureReportShare());
        assertTrue(health.warnings().isEmpty(), health.warnings().toString());
    }

    @Test
    void recoversTheSimulatorsFaultRates() {
        FeedHealth health = measure(faults(0.2, 0.1, 0.3, 0.05, 0), 5, Optional.of(CITY));
        assertEquals(0.1, health.duplicateShare(), 0.02);
        assertEquals(0.05, health.badPositionShare(), 0.015);
        assertEquals(0.7, health.tripShare(), 0.12);
        // One report in five is lost, so a fifth of the gaps are at least twice the interval.
        assertEquals(10, health.reportIntervalMedian());
        assertEquals(20, health.reportIntervalP90());
    }

    @Test
    void reportAgeGrowsWhenPollingIsSlower() {
        // Trips start late or early, so reports do not line up with the polls.
        FeedHealth fast = measure(faults(0, 0, 0, 0, 0), 1, Optional.empty());
        FeedHealth slow = measure(faults(0, 0, 0, 0, 0), 30, Optional.empty());
        assertEquals(0, fast.reportAgeP90());
        // Polling every 30 s sees each new report up to one 10 s report interval late.
        assertTrue(slow.reportAgeP90() >= 6 && slow.reportAgeP90() <= 9, "p90 " + slow.reportAgeP90());
        assertEquals(-1, slow.liveTripsInStaticGtfs());
    }

    @Test
    void fastClocksAndMissingTripsRaiseWarnings() {
        FeedHealth health = measure(faults(0, 0, 0.8, 0, 120), 10, Optional.of(CITY));
        assertTrue(health.futureReportShare() > 0.01);
        assertTrue(health.warnings().stream().anyMatch(w -> w.contains("future")), health.warnings().toString());
        assertTrue(health.warnings().stream().anyMatch(w -> w.contains("name a trip")));
    }

    @Test
    void anOutOfDateTimetableIsFlagged() {
        StaticGtfs older = SyntheticCity.generate(7, 28.61, 77.21, 1, 12, 10, 6, 10);
        FeedHealth health = measure(SimulationOptions.clean(1, DAY), 10, Optional.of(older));
        assertTrue(health.liveTripsInStaticGtfs() < health.liveTrips());
        assertTrue(health.warnings().stream().anyMatch(w -> w.contains("out of date")));
    }

    @Test
    void bytesThatAreNotAFeedAreCountedAndExplained() {
        FeedHealthMeter meter = new FeedHealthMeter();
        meter.add(Instant.EPOCH, "<html>Invalid key</html>".getBytes(StandardCharsets.UTF_8));
        FeedHealth health = meter.result(Optional.empty());
        assertEquals(1, health.unparseable());
        assertTrue(health.warnings().get(0).contains("check the URL and the key"));
        assertEquals(-1, health.reportIntervalMedian());
        assertTrue(health.toText().contains("n/a"));
    }

    @Test
    void textShowsTheFiguresAndStaticGtfsProblems() {
        StaticGtfs withProblems = new StaticGtfs(CITY.routes(), CITY.stops(), CITY.trips(), CITY.stopTimes(),
                Map.of("stop time at an unknown stop", 3));
        String text = measure(SimulationOptions.clean(1, DAY), 10, Optional.of(withProblems)).toText();
        assertTrue(text.lines().anyMatch(l -> l.startsWith("pings with a trip id ") && l.endsWith(" 100.0%")), text);
        assertTrue(text.lines().anyMatch(l -> l.startsWith("static GTFS: stop time at an unknown stop")
                && l.endsWith(" 3")), text);
    }
}
