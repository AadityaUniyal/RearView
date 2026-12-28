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

    /**
     * Hours start on the hour of the feed's local time, which in UTC can be any quarter hour: India is five and a
     * half hours ahead, Nepal five and three quarters. Every time zone's offset is a whole number of quarter hours.
     */
    public static final long QUARTER_HOUR_MILLIS = 900_000;

    public HourlySummary {
        Objects.requireNonNull(routeId, "routeId");
        Objects.requireNonNull(stopId, "stopId");
        Objects.requireNonNull(actual, "actual");
        Objects.requireNonNull(scheduled, "scheduled");
        if (hourStartMillis < 0 || hourStartMillis % QUARTER_HOUR_MILLIS != 0) {
            throw new IllegalArgumentException("not the start of an hour: " + hourStartMillis);
        }
        if (arrivals < 0) {
            throw new IllegalArgumentException("arrivals cannot be negative");
        }
    }

    /** The start of the UTC hour a time falls in. */
    public static long hourOf(long millis) {
        return hourOf(millis, 0);
    }

    /** The start of the hour a time falls in, for hours that start {@code offsetMillis} past each UTC hour. */
    public static long hourOf(long millis, long offsetMillis) {
        long offset = Math.floorMod(offsetMillis, HOUR_MILLIS);
        return Math.floorDiv(millis - offset, HOUR_MILLIS) * HOUR_MILLIS + offset;
    }
}
