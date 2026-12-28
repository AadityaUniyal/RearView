package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.WaitStats;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * The wait at one stop, for one route and direction, over one span of time: from the arrivals that happened and,
 * where the feed's timetable can be placed in time, from the ones it planned.
 */
public record WaitFigures(WaitStats actual, Optional<WaitStats> scheduled) {

    /** Actual average wait minus scheduled average wait, in seconds; empty without a usable timetable. */
    public OptionalDouble excessWaitSeconds() {
        return scheduled.map(actual::excessOver).orElse(OptionalDouble.empty());
    }
}
