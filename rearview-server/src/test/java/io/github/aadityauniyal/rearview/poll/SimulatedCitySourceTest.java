package io.github.aadityauniyal.rearview.poll;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.sim.SimulatedDays;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class SimulatedCitySourceTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final StaticGtfs CITY = SyntheticCity.generate(5, 28.61, 77.21, 2, 6, 15, 6, 9)
            .withTimezone(DELHI);
    private static final SimulatedDays DAYS = new SimulatedDays(CITY, 3);

    private static Instant delhi(String localTime) {
        return LocalDateTime.parse(localTime).atZone(DELHI).toInstant();
    }

    @Test
    void aServiceDayRunsFromFourInTheMorningToFourTheNext() {
        assertEquals(LocalDate.of(2026, 12, 20), DAYS.serviceDayAt(delhi("2026-12-21T03:59:59")));
        assertEquals(LocalDate.of(2026, 12, 21), DAYS.serviceDayAt(delhi("2026-12-21T04:00")));
        assertEquals(LocalDate.of(2026, 12, 21), DAYS.serviceDayAt(delhi("2026-12-21T23:59")));
    }

    @Test
    void eachFetchIsTheRunningDaysSnapshotAtThatSecond() {
        TestClock clock = new TestClock(delhi("2026-12-21T07:00"));
        SimulatedCitySource source = new SimulatedCitySource(DAYS, clock);
        byte[] first = source.fetch();
        assertArrayEquals(DAYS.day(LocalDate.of(2026, 12, 21)).snapshotAt(clock.instant().getEpochSecond()), first);
        assertTrue(first.length > 100, "buses are running at 07:00");

        clock.advance(Duration.ofDays(1));
        byte[] next = source.fetch();
        assertArrayEquals(DAYS.day(LocalDate.of(2026, 12, 22)).snapshotAt(clock.instant().getEpochSecond()), next,
                "the next day is the next day's simulation, not the first one run on");
    }

    @Test
    void theSameDayComesOutTheSameEveryTime() {
        long at = delhi("2026-12-21T07:30").getEpochSecond();
        assertArrayEquals(DAYS.day(LocalDate.of(2026, 12, 21)).snapshotAt(at),
                new SimulatedDays(CITY, 3).day(LocalDate.of(2026, 12, 21)).snapshotAt(at));
    }

    @Test
    void needsATimeZone() {
        assertThrows(IllegalArgumentException.class,
                () -> new SimulatedDays(SyntheticCity.generate(5, 28.61, 77.21, 1, 4, 15, 6, 7), 3));
    }
}
