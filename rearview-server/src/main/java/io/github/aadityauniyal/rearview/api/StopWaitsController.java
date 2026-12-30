package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.Route;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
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
 * How long people usually waited at one stop in one hour of a weekday or of a weekend, for every route that calls
 * there, in one answer: what a stop page and a list of saved stops need, without the week's every hour for every
 * route. As in {@link ReliabilityController}, every headway of the matching hours is pooled, so a busy day counts
 * for more than a quiet one.
 */
@RestController
public class StopWaitsController {

    /** Weekdays are Monday to Friday; the weekend is Saturday and Sunday. */
    public enum Day {
        WEEKDAY, WEEKEND;

        static Day of(DayOfWeek day) {
            return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY ? WEEKEND : WEEKDAY;
        }
    }

    /**
     * A route at the stop in one direction. {@code averageWaitSeconds} is null when no two buses were seen in a
     * matching hour.
     *
     * @param hours    how many matching finished hours went into it
     * @param arrivals buses seen at the stop in those hours
     */
    public record LineView(Integer directionId, String headsign, Double averageWaitSeconds, int hours, int arrivals) {
    }

    public record RouteWaitsView(String id, String name, List<LineView> lines) {
    }

    /** {@code from} and {@code to} are null, and every wait too, before any hour is finished. */
    public record StopWaitsView(String city, String stopId, String timezone, int hour, String day, int weeks,
            String from, String to, List<RouteWaitsView> routes) {
    }

    private final Timetables timetables;

    public StopWaitsController(Timetables timetables) {
        this.timetables = timetables;
    }

    @GetMapping("/api/cities/{city}/stops/{stop}/waits")
    public StopWaitsView waits(@PathVariable("city") String slug, @PathVariable("stop") String stopId,
            @RequestParam("hour") int hour, @RequestParam("day") String dayText,
            @RequestParam(name = "weeks", defaultValue = "4") int weeks) {
        if (hour < 0 || hour > 23) {
            throw new BadRequestException("hour must be 0 to 23");
        }
        Day day = switch (dayText) {
            case "weekday" -> Day.WEEKDAY;
            case "weekend" -> Day.WEEKEND;
            default -> throw new BadRequestException("day must be weekday or weekend");
        };
        if (weeks < 1 || weeks > ReliabilityController.MAX_WEEKS) {
            throw new BadRequestException("weeks must be 1 to " + ReliabilityController.MAX_WEEKS);
        }
        City city = timetables.city(slug);
        TimetableIndex index = timetables.index(slug);
        List<Route> routes = index.routesAt(stopId);
        if (routes.isEmpty()) {
            throw new NotFoundException("no such stop");
        }
        ZoneId zone = index.zone();
        try {
            OptionalLong watermark = city.reliability().watermark(city.feed());
            Long to = watermark.isPresent() ? watermark.getAsLong() : null;
            Long from = to == null ? null : to - Duration.ofDays(7L * weeks).toMillis();
            List<RouteWaitsView> views = new ArrayList<>();
            for (Route route : routes) {
                List<HourlySummary> hours = to == null ? List.of()
                        : city.reliability().summaries(city.feed(), route.id(), stopId, from, to);
                views.add(new RouteWaitsView(route.id(), route.displayName(),
                        lines(index.headings(route.id(), stopId), pools(hours, zone, hour, day))));
            }
            return new StopWaitsView(slug, stopId, zone.getId(), hour, dayText, weeks,
                    from == null ? null : Instant.ofEpochMilli(from).toString(),
                    to == null ? null : Instant.ofEpochMilli(to).toString(), views);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** What one direction's matching hours add up to. */
    static final class Pool {
        int hours;
        int arrivals;
        WaitStats actual = WaitStats.EMPTY;
    }

    /** The matching hours pooled per direction: 0, then 1, then none. */
    static Map<Integer, Pool> pools(List<HourlySummary> hours, ZoneId zone, int hour, Day day) {
        Map<Integer, Pool> pools = new TreeMap<>(Comparator.comparingInt((Integer d) -> d < 0 ? Integer.MAX_VALUE : d));
        for (HourlySummary summary : hours) {
            ZonedDateTime local = Instant.ofEpochMilli(summary.hourStartMillis()).atZone(zone);
            if (local.getHour() != hour || Day.of(local.getDayOfWeek()) != day) {
                continue;
            }
            Pool pool = pools.computeIfAbsent(summary.directionId(), k -> new Pool());
            pool.hours++;
            pool.arrivals += summary.arrivals();
            pool.actual = pool.actual.plus(summary.actual());
        }
        return pools;
    }

    /**
     * One line per direction the timetable heads in through the stop, each with its own figures; when it gives
     * none here, one per direction that has figures, named by none.
     */
    static List<LineView> lines(List<TimetableIndex.Direction> headings, Map<Integer, Pool> pools) {
        List<LineView> lines = new ArrayList<>();
        if (!headings.isEmpty()) {
            for (TimetableIndex.Direction heading : headings) {
                lines.add(line(heading.directionId(), heading.headsign(), pools.get(heading.directionId())));
            }
        } else {
            pools.forEach((direction, pool) -> lines.add(line(direction, "", pool)));
        }
        return lines;
    }

    private static LineView line(int directionId, String headsign, Pool pool) {
        Integer id = directionId < 0 ? null : directionId;
        if (pool == null) {
            return new LineView(id, headsign, null, 0, 0);
        }
        OptionalDouble wait = pool.actual.averageWaitSeconds();
        return new LineView(id, headsign, wait.isPresent() ? wait.getAsDouble() : null, pool.hours, pool.arrivals);
    }
}
