package io.github.aadityauniyal.rearview.sim;

/**
 * When a simulated bus really reached a stop: the answer arrival detection is measured against.
 *
 * @param arrivalSeconds   POSIX seconds, by the true clock rather than the vehicle's skewed one
 * @param scheduledSeconds the timetable's arrival, in POSIX seconds
 */
public record TrueArrival(String tripId, String routeId, String stopId, int sequence, String vehicleId,
        long arrivalSeconds, long scheduledSeconds) {
}
