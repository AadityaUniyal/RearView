package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.core.Ping;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** One vehicle's stored pings over a span of time, for replaying where it went. */
@RestController
public class VehicleController {

    /** The longest span one request can cover. */
    public static final Duration MAX_SPAN = Duration.ofHours(24);

    /** The most points one answer holds: a day of pings every five seconds. */
    public static final int MAX_POINTS = 17_280;

    /**
     * One ping. Fields the vehicle did not report are null.
     *
     * @param time            when the vehicle measured its position, ISO-8601 in UTC
     * @param receivedAt      when RearView fetched it
     * @param timeFromHeader  true if the vehicle gave no time and the feed's own time was used
     * @param bearing         degrees clockwise from north
     * @param speed           metres per second
     */
    public record Point(String time, String receivedAt, boolean timeFromHeader, double latitude, double longitude,
            Double bearing, Double speed, String routeId, String tripId) {
    }

    /**
     * @param truncated true if the span held more than {@link #MAX_POINTS} pings and only the earliest are given;
     *                  ask again from just after the last one for the rest
     */
    public record TrackView(String city, String vehicleId, String from, String to, boolean truncated,
            List<Point> points) {
    }

    private final Timetables timetables;

    public VehicleController(Timetables timetables) {
        this.timetables = timetables;
    }

    /**
     * The vehicle's pings with {@code from <= time < to}, oldest first. A vehicle with no pings in the span, or none
     * ever, gives no points: a feed's vehicles come and go, so an unknown id is not an error.
     */
    @GetMapping("/api/cities/{city}/vehicles/{vehicle}/track")
    public TrackView track(@PathVariable("city") String slug, @PathVariable("vehicle") String vehicleId,
            @RequestParam("from") String fromText, @RequestParam("to") String toText) {
        City city = timetables.city(slug);
        if (vehicleId.getBytes(StandardCharsets.UTF_8).length > Ping.MAX_ID_BYTES) {
            throw new BadRequestException("vehicle id is too long");
        }
        Instant from = time("from", fromText);
        Instant to = time("to", toText);
        if (!to.isAfter(from)) {
            throw new BadRequestException("to must be after from");
        }
        if (Duration.between(from, to).compareTo(MAX_SPAN) > 0) {
            throw new BadRequestException("from and to must be at most 24 hours apart");
        }
        if (from.toEpochMilli() < 0) {
            throw new BadRequestException("from must not be before 1970");
        }
        List<Ping> pings;
        try {
            pings = city.pings().vehicleTrack(city.feed(), vehicleId, from.toEpochMilli(), to.toEpochMilli(),
                    MAX_POINTS + 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        boolean truncated = pings.size() > MAX_POINTS;
        List<Point> points = (truncated ? pings.subList(0, MAX_POINTS) : pings).stream()
                .map(VehicleController::point).toList();
        return new TrackView(slug, vehicleId, from.toString(), to.toString(), truncated, points);
    }

    private static Instant time(String name, String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new BadRequestException(name + " must be a time such as 2026-12-21T08:00:00Z");
        }
    }

    static Point point(Ping ping) {
        return new Point(Instant.ofEpochMilli(ping.timestampMillis()).toString(),
                Instant.ofEpochMilli(ping.receivedAtMillis()).toString(), ping.timestampFromHeader(),
                ping.latitudeE6() / 1e6, ping.longitudeE6() / 1e6, bearing(ping), speed(ping), orNull(ping.routeId()),
                orNull(ping.tripId()));
    }

    /** Degrees clockwise from north, or null if the vehicle gave none. */
    static Double bearing(Ping ping) {
        return ping.bearingCentidegrees() == Ping.NONE ? null : ping.bearingCentidegrees() / 100.0;
    }

    /** Metres per second, or null if the vehicle gave none. */
    static Double speed(Ping ping) {
        return ping.speedCmPerSecond() == Ping.NONE ? null : ping.speedCmPerSecond() / 100.0;
    }

    static String orNull(String id) {
        return id.isEmpty() ? null : id;
    }
}
