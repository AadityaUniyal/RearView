package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.WaitStats;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.TreeMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * How long people waited at a stop, by weekday and hour, over the last few weeks of finished hours.
 *
 * <p>Each cell pools every headway of its hours, so a cell's average wait is the wait over all those weeks, not an
 * average of weekly averages, which would weigh a quiet week like a busy one. Its excess wait compares the hours
 * that have a timetable with what the timetable promised for them. The worst week's average shows how bad that
 * hour can get, and the longest gap the longest anyone could have stood there.
 */
@RestController
public class ReliabilityController {

    /** The most weeks one request can cover. */
    public static final int MAX_WEEKS = 26;

    /**
     * One weekday and hour. Waits are null where there was nothing to measure: no two buses to make a headway,
     * or no timetable to compare with.
     *
     * @param hours                   how many finished hours went into it, one per week at most
     * @param arrivals                buses seen at the stop in those hours
     * @param averageWaitSeconds      the average wait of someone arriving at a random moment, all hours pooled
     * @param scheduledWaitSeconds    the same from the timetable, over the hours that have one
     * @param excessWaitSeconds       the first minus the second, over the hours that have a timetable
     * @param worstWeekWaitSeconds    the highest of the hours' own average waits
     * @param longestGapSeconds       the longest headway in any of the hours
     */
    public record Cell(String weekday, int hour, int hours, int arrivals, Double averageWaitSeconds,
            Double scheduledWaitSeconds, Double excessWaitSeconds, Double worstWeekWaitSeconds,
            Long longestGapSeconds) {
    }

    /** One direction's cells, Monday first, then by hour; {@code directionId} is null where the timetable has none. */
    public record DirectionView(Integer directionId, List<Cell> cells) {
    }

    /**
     * @param from the start of the first hour covered, ISO-8601 in UTC
     * @param to   the end of the last finished hour covered; null, with no cells, before any hour is finished
     */
    public record ReliabilityView(String city, String routeId, String stopId, String timezone, int weeks, String from,
            String to, List<DirectionView> directions) {
    }

    private final Timetables timetables;

    public ReliabilityController(Timetables timetables) {
        this.timetables = timetables;
    }

    @GetMapping("/api/cities/{city}/routes/{route}/stops/{stop}/reliability")
    public ReliabilityView reliability(@PathVariable("city") String slug, @PathVariable("route") String routeId,
            @PathVariable("stop") String stopId, @RequestParam(name = "weeks", defaultValue = "4") int weeks) {
        if (weeks < 1 || weeks > MAX_WEEKS) {
            throw new BadRequestException("weeks must be 1 to " + MAX_WEEKS);
        }
        City city = timetables.city(slug);
        TimetableIndex index = timetables.index(slug);
        if (index.directions(routeId).isEmpty()) {
            throw new NotFoundException("no such route");
        }
        if (!index.serves(routeId, stopId)) {
            throw new NotFoundException("no such stop on this route");
        }
        ZoneId zone = index.gtfs().timezone().orElse(ZoneOffset.UTC);
        try {
            OptionalLong watermark = city.reliability().watermark(city.feed());
            if (watermark.isEmpty()) {
                return new ReliabilityView(slug, routeId, stopId, zone.getId(), weeks, null, null, List.of());
            }
            long to = watermark.getAsLong();
            long from = to - Duration.ofDays(7L * weeks).toMillis();
            List<HourlySummary> hours = city.reliability().summaries(city.feed(), routeId, stopId, from, to);
            return new ReliabilityView(slug, routeId, stopId, zone.getId(), weeks,
                    Instant.ofEpochMilli(from).toString(), Instant.ofEpochMilli(to).toString(), cells(hours, zone));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** What one cell's hours add up to. */
    private static final class Pool {
        int hours;
        int arrivals;
        WaitStats actual = WaitStats.EMPTY;
        WaitStats actualWithTimetable = WaitStats.EMPTY;
        WaitStats scheduled = WaitStats.EMPTY;
        double worst = Double.NaN;

        void add(HourlySummary hour) {
            hours++;
            arrivals += hour.arrivals();
            actual = actual.plus(hour.actual());
            hour.scheduled().ifPresent(s -> {
                scheduled = scheduled.plus(s);
                actualWithTimetable = actualWithTimetable.plus(hour.actual());
            });
            OptionalDouble own = hour.actual().averageWaitSeconds();
            if (own.isPresent() && !(own.getAsDouble() <= worst)) {
                worst = own.getAsDouble();
            }
        }
    }

    static List<DirectionView> cells(List<HourlySummary> hours, ZoneId zone) {
        // Direction 0, then 1, then none; within one, Monday 00:00 first.
        Map<Integer, Map<Integer, Pool>> pools = new TreeMap<>((a, b) -> Integer.compare(a < 0 ? 2 : a, b < 0 ? 2 : b));
        for (HourlySummary hour : hours) {
            ZonedDateTime local = Instant.ofEpochMilli(hour.hourStartMillis()).atZone(zone);
            int slot = (local.getDayOfWeek().getValue() - 1) * 24 + local.getHour();
            pools.computeIfAbsent(hour.directionId(), k -> new TreeMap<>())
                    .computeIfAbsent(slot, k -> new Pool()).add(hour);
        }
        List<DirectionView> out = new ArrayList<>();
        pools.forEach((direction, bySlot) -> {
            List<Cell> cells = new ArrayList<>();
            bySlot.forEach((slot, pool) -> cells.add(new Cell(DayOfWeek.of(slot / 24 + 1).name(), slot % 24,
                    pool.hours, pool.arrivals, value(pool.actual.averageWaitSeconds()),
                    value(pool.scheduled.averageWaitSeconds()),
                    value(pool.actualWithTimetable.excessOver(pool.scheduled)),
                    Double.isNaN(pool.worst) ? null : pool.worst,
                    pool.actual.headways() == 0 ? null : pool.actual.maxSeconds())));
            out.add(new DirectionView(direction < 0 ? null : direction, cells));
        });
        return out;
    }

    private static Double value(OptionalDouble value) {
        return value.isPresent() ? value.getAsDouble() : null;
    }
}
