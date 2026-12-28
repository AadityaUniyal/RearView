package io.github.aadityauniyal.rearview.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.ServiceCalendar;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class WaitCalculatorTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final LocalDate MONDAY = LocalDate.of(2026, 3, 2);

    /**
     * Route R, direction 0, serving stop A every 10 minutes from 07:00 to 08:50 on weekdays, plus one trip at
     * 24:30:00, which is 00:30 the next morning.
     */
    private static StaticGtfs timetable(ZoneId zone, Set days) {
        Map<String, Trip> trips = new HashMap<>();
        Map<String, List<StopTime>> times = new HashMap<>();
        List<Integer> starts = new ArrayList<>();
        for (int minute = 7 * 60; minute < 9 * 60; minute += 10) {
            starts.add(minute * 60);
        }
        starts.add(24 * 3600 + 30 * 60);
        for (int seconds : starts) {
            String id = "R-" + seconds;
            trips.put(id, new Trip(id, "R", "WK", 0, "East"));
            times.put(id, List.of(new StopTime("A", 1, seconds, seconds)));
        }
        ServiceCalendar.Builder calendar = ServiceCalendar.builder();
        calendar.weekly("WK", days.days, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        return new StaticGtfs(Map.of("R", new Route("R", "1", "R", 3)), Map.of("A", new Stop("A", "A", 28.6, 77.2)),
                trips, times, Map.of(), Optional.of(zone), calendar.build());
    }

    private record Set(EnumSet<DayOfWeek> days) {
    }

    private static final Set WEEKDAYS = new Set(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));

    private static long at(LocalDate date, int hour, int minute) {
        return LocalDateTime.of(date, java.time.LocalTime.of(hour, minute)).atZone(DELHI).toInstant().toEpochMilli();
    }

    private static List<String> clock(List<StopArrival> arrivals, ZoneId zone) {
        return arrivals.stream().map(a -> Instant.ofEpochMilli(a.arrivalMillis()).atZone(zone).toLocalDateTime()
                .toString()).sorted().toList();
    }

    @Test
    void theTimetableBecomesInstantsOnTheDaysItRuns() {
        ScheduledArrivals schedule = ScheduledArrivals.of(timetable(DELHI, WEEKDAYS)).orElseThrow();
        List<StopArrival> morning = schedule.between(1, "R", 0, "A", at(MONDAY, 8, 0), at(MONDAY, 9, 0));
        assertEquals(List.of("2026-03-02T08:00", "2026-03-02T08:10", "2026-03-02T08:20", "2026-03-02T08:30",
                "2026-03-02T08:40", "2026-03-02T08:50"), clock(morning, DELHI));
        assertEquals("R-28800", morning.stream().filter(a -> a.arrivalMillis() == at(MONDAY, 8, 0)).findFirst()
                .orElseThrow().tripId());
        LocalDate sunday = MONDAY.minusDays(1);
        assertEquals(List.of(), schedule.between(1, "R", 0, "A", at(sunday, 0, 0), at(sunday, 23, 59)));
        // Monday's 24:30 trip runs at 00:30 on Tuesday; Sunday's would be Monday 00:30, but Sunday has no service.
        assertEquals(List.of("2026-03-03T00:30"), clock(schedule.between(1, "R", 0, "A", at(MONDAY.plusDays(1), 0, 0),
                at(MONDAY.plusDays(1), 1, 0)), DELHI));
        assertEquals(List.of(), schedule.between(1, "R", 0, "A", at(MONDAY, 0, 0), at(MONDAY, 1, 0)));
        assertEquals(List.of(), schedule.between(1, "R", 1, "A", at(MONDAY, 0, 0), at(MONDAY, 23, 0)));
    }

    @Test
    void onTheDayClocksGoForwardEightIsStillEightOnTheWallClock() {
        ZoneId newYork = ZoneId.of("America/New_York");
        ScheduledArrivals schedule = ScheduledArrivals.of(timetable(newYork, new Set(EnumSet.allOf(DayOfWeek.class))))
                .orElseThrow();
        LocalDate change = LocalDate.of(2026, 3, 8);
        long from = change.atStartOfDay(newYork).toInstant().toEpochMilli();
        List<StopArrival> day = schedule.between(1, "R", 0, "A", from, from + 86_400_000L);
        // Saturday's 24:30 trip is at 00:30, before the change; the 07:00 trip is at 07:00, after it.
        assertTrue(clock(day, newYork).contains("2026-03-08T00:30"));
        assertTrue(clock(day, newYork).contains("2026-03-08T07:00"), clock(day, newYork).toString());
    }

    @Test
    void bunchedBusesWaitLongerThanTheTimetablePromises() {
        WaitCalculator calculator = new WaitCalculator(timetable(DELHI, WEEKDAYS), Duration.ofHours(2));
        assertTrue(calculator.hasTimetable());
        List<StopArrival> actual = new ArrayList<>();
        int[][] seen = {{7, 50}, {8, 0}, {8, 0}, {8, 20}, {8, 20}, {8, 40}, {8, 40}};
        for (int i = 0; i < seen.length; i++) {
            actual.add(new StopArrival(1, "R", 0, "A", 1, "R-" + i, "BUS-" + i, at(MONDAY, seen[i][0], seen[i][1])));
        }
        actual.add(new StopArrival(1, "R", 1, "A", 1, "other", "BUS-X", at(MONDAY, 8, 5)));
        WaitFigures figures = calculator.figures(1, "R", 0, "A", at(MONDAY, 8, 0), at(MONDAY, 9, 0), actual);
        // Headways closing in the hour: 600, 0, 1200, 0, 1200, 0 against a timetable of six 600s.
        assertEquals(new WaitStats(6, 3000, 3_240_000, 1200), figures.actual());
        assertEquals(Optional.of(new WaitStats(6, 3600, 2_160_000, 600)), figures.scheduled());
        assertEquals(540, figures.actual().averageWaitSeconds().getAsDouble(), 1e-9);
        assertEquals(OptionalDouble.of(240), figures.excessWaitSeconds());
    }

    @Test
    void withoutATimeZoneOrCalendarThereIsNoExcessWait() {
        StaticGtfs noZone = new StaticGtfs(timetable(DELHI, WEEKDAYS).routes(), timetable(DELHI, WEEKDAYS).stops(),
                timetable(DELHI, WEEKDAYS).trips(), timetable(DELHI, WEEKDAYS).stopTimes(), Map.of());
        WaitCalculator calculator = new WaitCalculator(noZone, Duration.ofHours(2));
        assertFalse(calculator.hasTimetable());
        assertTrue(ScheduledArrivals.of(noZone.withTimezone(DELHI)).isEmpty(), "the calendar is only assumed");
        List<StopArrival> actual = List.of(new StopArrival(1, "R", 0, "A", 1, "t1", "a", at(MONDAY, 8, 0)),
                new StopArrival(1, "R", 0, "A", 1, "t2", "b", at(MONDAY, 8, 10)));
        WaitFigures figures = calculator.figures(1, "R", 0, "A", at(MONDAY, 8, 0), at(MONDAY, 9, 0), actual);
        assertEquals(OptionalDouble.of(300), figures.actual().averageWaitSeconds());
        assertEquals(OptionalDouble.empty(), figures.excessWaitSeconds());
    }
}
