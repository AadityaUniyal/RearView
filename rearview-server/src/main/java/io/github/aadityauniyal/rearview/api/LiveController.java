package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.core.Ping;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where a city's buses are now, as context for its history: what RearView answers is how reliable a stop has
 * been, and this only shows the buses on the map beside it. Positions older than {@link #MAX_AGE} are left out,
 * as a bus that stopped reporting may be anywhere.
 */
@RestController
public class LiveController {

    /** The oldest position shown. */
    public static final Duration MAX_AGE = Duration.ofMinutes(5);

    /**
     * One bus. Fields it did not report are null.
     *
     * @param ageSeconds how long before the answer it measured its position; 0 if its clock is ahead
     */
    public record Vehicle(String vehicleId, String time, long ageSeconds, double latitude, double longitude,
            Double bearing, Double speed, String routeId, String tripId) {
    }

    /**
     * @param at       when the answer was made
     * @param routeId  the route asked for, or null for every bus
     * @param vehicles in order of vehicle id
     */
    public record LiveView(String city, String at, long maxAgeSeconds, String routeId, List<Vehicle> vehicles) {
    }

    private final Timetables timetables;
    private final Clock clock;

    public LiveController(Timetables timetables, Clock clock) {
        this.timetables = timetables;
        this.clock = clock;
    }

    @GetMapping("/api/cities/{city}/live")
    public LiveView live(@PathVariable("city") String slug,
            @RequestParam(name = "route", required = false) String routeId) {
        City city = timetables.city(slug);
        if (routeId != null && timetables.index(slug).directions(routeId).isEmpty()) {
            throw new NotFoundException("no such route");
        }
        Instant now = clock.instant();
        long nowMillis = now.toEpochMilli();
        List<Vehicle> vehicles = city.live().since(nowMillis - MAX_AGE.toMillis()).stream()
                .filter(ping -> routeId == null || ping.routeId().equals(routeId))
                .map(ping -> vehicle(ping, nowMillis)).toList();
        return new LiveView(slug, now.toString(), MAX_AGE.toSeconds(), routeId, vehicles);
    }

    private static Vehicle vehicle(Ping ping, long nowMillis) {
        return new Vehicle(ping.vehicleId(), Instant.ofEpochMilli(ping.timestampMillis()).toString(),
                Math.max(0, (nowMillis - ping.timestampMillis()) / 1000), ping.latitudeE6() / 1e6,
                ping.longitudeE6() / 1e6, VehicleController.bearing(ping), VehicleController.speed(ping),
                VehicleController.orNull(ping.routeId()), VehicleController.orNull(ping.tripId()));
    }
}
