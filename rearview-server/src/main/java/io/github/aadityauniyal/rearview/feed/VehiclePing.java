package io.github.aadityauniyal.rearview.feed;

import java.util.Objects;

/**
 * One vehicle's reported position in one snapshot.
 *
 * <p>GTFS-Realtime leaves most fields optional, and live feeds do leave them out. Missing text fields are empty
 * strings, a missing bearing or speed is {@code NaN}, and a missing timestamp is {@code 0}, which no real ping can
 * carry.
 *
 * @param vehicleId        the vehicle's id, or its label if it has no id
 * @param tripId           the trip it is serving, or empty
 * @param routeId          the route of that trip, or empty
 * @param latitude         degrees
 * @param longitude        degrees
 * @param bearing          degrees clockwise from north, or {@code NaN}
 * @param speed            metres per second, or {@code NaN}
 * @param timestampSeconds when the vehicle measured its position, in POSIX seconds, or {@code 0}
 */
public record VehiclePing(
        String vehicleId,
        String tripId,
        String routeId,
        double latitude,
        double longitude,
        float bearing,
        float speed,
        long timestampSeconds) {

    public VehiclePing {
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(tripId, "tripId");
        Objects.requireNonNull(routeId, "routeId");
    }

    public boolean hasTrip() {
        return !tripId.isEmpty();
    }

    public boolean hasTimestamp() {
        return timestampSeconds != 0;
    }
}
