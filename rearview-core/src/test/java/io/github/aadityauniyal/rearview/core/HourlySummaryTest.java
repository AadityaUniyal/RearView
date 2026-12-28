package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class HourlySummaryTest {

    private static final long H = HourlySummary.HOUR_MILLIS;
    private static final long INDIA = (5 * 60 + 30) * 60_000L;
    private static final long NEPAL = (5 * 60 + 45) * 60_000L;

    @Test
    void localHoursStartWhereTheOffsetSays() {
        long utc0815 = 8 * H + 15 * 60_000;
        assertEquals(8 * H, HourlySummary.hourOf(utc0815));
        assertEquals(7 * H + 30 * 60_000, HourlySummary.hourOf(utc0815, INDIA), "13:45 IST is in the 13:00 hour");
        assertEquals(7 * H + 45 * 60_000, HourlySummary.hourOf(utc0815, NEPAL));
        assertEquals(8 * H + 30 * 60_000, HourlySummary.hourOf(8 * H + 30 * 60_000, INDIA), "a start is its own hour");
        assertEquals(8 * H, HourlySummary.hourOf(8 * H, -4 * H), "whole-hour offsets, either side, change nothing");
    }

    @Test
    void anHourMustStartOnAQuarterHour() {
        new HourlySummary(1, "R", 0, "A", 7 * H + 45 * 60_000, 0, WaitStats.EMPTY, Optional.empty());
        assertThrows(IllegalArgumentException.class,
                () -> new HourlySummary(1, "R", 0, "A", 7 * H + 60_000, 0, WaitStats.EMPTY, Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> new HourlySummary(1, "R", 0, "A", 0, -1, WaitStats.EMPTY, Optional.empty()));
    }
}
