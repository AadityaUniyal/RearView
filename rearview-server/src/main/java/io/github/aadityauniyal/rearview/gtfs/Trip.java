package io.github.aadityauniyal.rearview.gtfs;

/** A row of trips.txt. Direction is 0 or 1, or -1 when the feed does not give one or gives something else. */
public record Trip(String id, String routeId, String serviceId, int directionId, String headsign) {

    public Trip {
        if (directionId != 0 && directionId != 1) {
            directionId = -1;
        }
    }
}
