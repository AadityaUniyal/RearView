package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * The pipeline's accuracy on simulated days, held as regression bounds. The figures each bound comes from are in
 * docs/EVALUATION.md; a change that moves them should update both.
 */
class ArrivalCheckTest {

    static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    static final long DAY = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), DELHI);
    static final StaticGtfs CITY = SyntheticCity.generate(11, 28.61, 77.21, 4, 12, 10, 6, 10).withTimezone(DELHI);

    @Test
    void aCleanFeedIsDetectedCompletelyAndItsWaitsExactly() throws IOException {
        ArrivalCheck.Report report = ArrivalCheck.run(CITY, SimulationOptions.clean(5, DAY), 10);
        assertEquals(report.trueArrivals(), report.matched(), report.toText());
        assertEquals(report.detected(), report.matched());
        // Measured: every arrival about 5 s early, as the first ping inside 50 m comes on the approach.
        assertTrue(report.timingError().median() <= 0 && report.timingError().median() >= -10, report.toText());
        assertTrue(report.absoluteTimingError().p90() <= 10, report.toText());
        // Every stop has a ping inside its radius, so nothing needs filling in.
        assertEquals(0, report.interpolated(), report.toText());
        // A shift common to every bus cancels out of the headways.
        assertTrue(Math.abs(report.pooledWaitError()) < 0.01, report.toText());
    }

    @Test
    void aMessyFeedMissesBusesAndThatMakesWaitsLookLonger() throws IOException {
        ArrivalCheck.Report report = ArrivalCheck.run(CITY, SimulationOptions.messy(5, DAY), 10);
        // Measured: precision 100%, recall 94.9% among buses that give their trip, |error| median 14 s.
        assertTrue(report.precision() >= 0.99, report.toText());
        assertTrue(report.recallWithTripId() >= 0.93, report.toText());
        assertTrue(report.absoluteTimingError().median() <= 15, report.toText());
        // Measured: the trip matcher finds 91.3% of the arrivals of buses that never give their trip.
        assertTrue(report.recallWithoutTripId() >= 0.85, report.toText());
        // Measured: +18.7%, from +42.8% before trip-less buses were matched. Each missed bus joins two headways
        // into one long one, which the average wait weighs by its square. What is left is mostly the first and
        // last stops of trips.
        assertTrue(report.pooledWaitError() > 0 && report.pooledWaitError() < 0.3, report.toText());
    }

    @Test
    void stopsPassedBetweenSlowerPingsAreFilledIn() throws IOException {
        ArrivalCheck.Report report = ArrivalCheck.run(CITY, SimulationOptions.messy(5, DAY), 30);
        // Measured: 16 stops filled in, |error| median 23 s; recall 87.9% among buses that give their trip.
        assertTrue(report.interpolated() > 0, report.toText());
        assertTrue(report.interpolatedError().median() <= 30, report.toText());
        assertTrue(report.precision() >= 0.99, report.toText());
        assertTrue(report.recallWithTripId() >= 0.86, report.toText());
    }
}
