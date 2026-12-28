package io.github.aadityauniyal.rearview.core;

import java.util.Objects;
import java.util.Optional;

/**
 * One hour at one stop, for one route and direction: how many buses came, and the headway sums that give the
 * wait. A stop the timetable served that hour but no bus was seen at has a summary too, with no arrivals, so a
 * cancelled hour shows up instead of vanishing.
 *
 * @param arrivals  buses seen arriving in the hour
 * @param actual    headways closing in the hour
 * @param scheduled the timetable's headways closing in the hour, when the feed's timetable can be placed in time
 */
public record HourlySummary(int feed, String routeId, int directionId, String stopId, long hourStartMillis,
        int arrivals, WaitStats actual, Optional<WaitStats> scheduled) {

    public static final long HOUR_MILLIS = 3_600_000;

    public HourlySummary {
        Objects.requireNonNull(routeId, "routeId");
        Objects.requireNonNull(stopId, "stopId");
        Objects.requireNonNull(actual, "actual");
        Objects.requireNonNull(scheduled, "scheduled");
        if (hourStartMillis < 0 || hourStartMillis % HOUR_MILLIS != 0) {
            throw new IllegalArgumentException("not the start of an hour: " + hourStartMillis);
        }
        if (arrivals < 0) {
            throw new IllegalArgumentException("arrivals cannot be negative");
        }
    }

    /** The start of the hour a time falls in. */
    public static long hourOf(long millis) {
        return Math.floorDiv(millis, HOUR_MILLIS) * HOUR_MILLIS;
    }
}
