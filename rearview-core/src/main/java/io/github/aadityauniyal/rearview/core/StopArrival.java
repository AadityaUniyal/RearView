package io.github.aadityauniyal.rearview.core;

import java.util.Objects;

/**
 * A bus reaching a stop on a trip: the event every reliability figure is built from.
 *
 * @param directionId   0 or 1 as the static GTFS gives it, or {@link Ping#NONE}
 * @param stopSequence  the stop's place in the trip, from stop_times.txt, which tells apart two visits to one stop
 * @param arrivalMillis when the bus was first seen at the stop, by the vehicle's clock, in ms since 1970
 * @param interpolated  true when no ping was near the stop and the time was estimated from the pings either side
 */
public record StopArrival(int feed, String routeId, int directionId, String stopId, int stopSequence, String tripId,
        String vehicleId, long arrivalMillis, boolean interpolated) {

    /** An arrival seen directly: a ping near the stop. */
    public StopArrival(int feed, String routeId, int directionId, String stopId, int stopSequence, String tripId,
            String vehicleId, long arrivalMillis) {
        this(feed, routeId, directionId, stopId, stopSequence, tripId, vehicleId, arrivalMillis, false);
    }

    public StopArrival {
        Objects.requireNonNull(routeId, "routeId");
        Objects.requireNonNull(stopId, "stopId");
        Objects.requireNonNull(tripId, "tripId");
        Objects.requireNonNull(vehicleId, "vehicleId");
        if (feed < 0 || feed > Ping.MAX_FEED) {
            throw new IllegalArgumentException("feed must be 0 to " + Ping.MAX_FEED);
        }
        if (routeId.isEmpty() || stopId.isEmpty() || tripId.isEmpty() || vehicleId.isEmpty()) {
            throw new IllegalArgumentException("route, stop, trip and vehicle ids are required");
        }
        if (directionId != Ping.NONE && directionId != 0 && directionId != 1) {
            throw new IllegalArgumentException("direction must be 0, 1 or NONE");
        }
        if (stopSequence < 0 || arrivalMillis < 0) {
            throw new IllegalArgumentException("stop sequence and arrival time must not be negative");
        }
    }
}
