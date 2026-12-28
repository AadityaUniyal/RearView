package io.github.aadityauniyal.rearview.gtfs;

/** A row of routes.txt. Route type is the GTFS code: 3 is bus. */
public record Route(String id, String shortName, String longName, int type) {

    /** The short name if there is one, else the long name, else the id. */
    public String displayName() {
        if (!shortName.isEmpty()) {
            return shortName;
        }
        return longName.isEmpty() ? id : longName;
    }
}
