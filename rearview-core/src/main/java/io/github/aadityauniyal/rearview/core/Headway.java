package io.github.aadityauniyal.rearview.core;

/**
 * The time between two consecutive arrivals of one route and direction at one stop: how long a passenger who
 * just missed the first bus waits for the next.
 *
 * @param fromMillis      the earlier arrival
 * @param toMillis        the later arrival, which closes the headway; a headway belongs to the hour this is in
 * @param previousVehicle the vehicle that made the earlier arrival
 * @param vehicle         the vehicle that made the later one
 */
public record Headway(int feed, String routeId, int directionId, String stopId, long fromMillis, long toMillis,
        String previousVehicle, String vehicle) {

    public Headway {
        if (toMillis < fromMillis) {
            throw new IllegalArgumentException("a headway cannot end before it starts");
        }
    }

    /** The headway in whole seconds, rounded to the nearest. */
    public long seconds() {
        return Math.round((toMillis - fromMillis) / 1000.0);
    }
}
