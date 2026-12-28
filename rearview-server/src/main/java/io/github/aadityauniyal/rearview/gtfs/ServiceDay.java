package io.github.aadityauniyal.rearview.gtfs;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/** Where a GTFS service day's times count from. */
public final class ServiceDay {

    private ServiceDay() {
    }

    /**
     * The instant GTFS times on {@code date} count from: noon minus twelve hours, local time. That is midnight
     * except on the days clocks change, where it keeps an 08:00:00 trip at 08:00 on the wall clock.
     */
    public static Instant start(LocalDate date, ZoneId zone) {
        return date.atTime(LocalTime.NOON).atZone(zone).toInstant().minusSeconds(12 * 3600);
    }
}
