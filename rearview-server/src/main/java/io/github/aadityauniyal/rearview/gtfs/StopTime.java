package io.github.aadityauniyal.rearview.gtfs;

/**
 * A row of stop_times.txt. Times are seconds after midnight of the service day and can pass 24 hours for trips
 * that run past midnight. A stop that is not a timepoint may have no times; those are {@link #NO_TIME}.
 */
public record StopTime(String stopId, int sequence, int arrivalSeconds, int departureSeconds) {

    public static final int NO_TIME = -1;

    public boolean hasTimes() {
        return arrivalSeconds != NO_TIME && departureSeconds != NO_TIME;
    }
}
