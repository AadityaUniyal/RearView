package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.core.Ping;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every bus seen on one route over a span of time, for playing the route back. */
@RestController
public class ReplayController {

    /** The longest span one request can cover: a rush hour with room either side. */
    public static final Duration MAX_SPAN = Duration.ofHours(3);

    /** The most points one answer holds, as for one vehicle's track. */
    public static final int MAX_POINTS = VehicleController.MAX_POINTS;

    /**
     * Where a bus was. Fields it did not report are null.
     *
     * @param time    when it measured its position, ISO-8601 in UTC
     * @param bearing degrees clockwise from north
     */
    public record Point(String time, double latitude, double longitude, Double bearing, String tripId) {
    }

    /** One bus's points on the route, oldest first. */
    public record Trail(String vehicleId, List<Point> points) {
    }

    /**
     * @param truncated true if the span held more than {@link #MAX_POINTS} pings and only the earliest are given;
     *                  ask again from just after the last one for the rest
     * @param vehicles  by vehicle id
     */
    public record ReplayView(String city, String routeId, String from, String to, boolean truncated,
            List<Trail> vehicles) {
    }

    private final Timetables timetables;

    public ReplayController(Timetables timetables) {
        this.timetables = timetables;
    }

    /**
     * The pings with {@code from <= time < to} of every bus that named this route then. A bus that changed route
     * part way shows only while it was on this one; buses that named no route cannot be placed on any.
     */
    @GetMapping("/api/cities/{city}/routes/{route}/replay")
    public ReplayView replay(@PathVariable("city") String slug, @PathVariable("route") String routeId,
            @RequestParam("from") String fromText, @RequestParam("to") String toText) {
        City city = timetables.city(slug);
        if (timetables.index(slug).directions(routeId).isEmpty()) {
            throw new NotFoundException("no such route");
        }
        TimeSpan span = TimeSpan.parse(fromText, toText, MAX_SPAN);
        List<Ping> pings;
        try {
            pings = city.pings().routePings(city.feed(), routeId, span.from().toEpochMilli(),
                    span.to().toEpochMilli(), MAX_POINTS + 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        boolean truncated = pings.size() > MAX_POINTS;
        Map<String, List<Point>> byVehicle = new TreeMap<>();
        for (Ping ping : truncated ? pings.subList(0, MAX_POINTS) : pings) {
            byVehicle.computeIfAbsent(ping.vehicleId(), k -> new ArrayList<>()).add(new Point(
                    Instant.ofEpochMilli(ping.timestampMillis()).toString(), ping.latitudeE6() / 1e6,
                    ping.longitudeE6() / 1e6, VehicleController.bearing(ping), VehicleController.orNull(ping.tripId())));
        }
        List<Trail> vehicles = new ArrayList<>();
        byVehicle.forEach((vehicle, points) -> vehicles.add(new Trail(vehicle, points)));
        return new ReplayView(slug, routeId, span.from().toString(), span.to().toString(), truncated, vehicles);
    }
}
