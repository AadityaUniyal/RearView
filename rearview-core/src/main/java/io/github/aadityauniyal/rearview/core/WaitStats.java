package io.github.aadityauniyal.rearview.core;

import java.util.Collection;
import java.util.OptionalDouble;

/**
 * Sums over a set of headways, from which the average wait follows. Sums rather than averages are kept so that
 * hours, days and weeks combine exactly: the wait over four weeks of Monday 8am is the {@link #plus(WaitStats)
 * sum} of four hourly figures, not an average of averages.
 *
 * <p>A passenger who turns up at a random moment waits on average {@code Σh² / (2·Σh)}, which is half the mean
 * headway times {@code 1 + cv²}, where cv is the headways' coefficient of variation. Ten-minute headways give a
 * five-minute wait; the same buses bunched into pairs 0 and 20 minutes apart give ten. That figure assumes
 * passengers do not time their arrival, which holds for frequent service and not for a bus every half hour.
 *
 * <p>Headways are whole seconds, so the sum of squares stays far inside a {@code long} for any realistic span.
 */
public record WaitStats(long headways, long sumSeconds, long sumSquares, long maxSeconds) {

    public static final WaitStats EMPTY = new WaitStats(0, 0, 0, 0);

    public WaitStats {
        if (headways < 0 || sumSeconds < 0 || sumSquares < 0 || maxSeconds < 0) {
            throw new IllegalArgumentException("wait sums cannot be negative");
        }
    }

    public static WaitStats of(Collection<Headway> headways) {
        WaitStats stats = EMPTY;
        for (Headway headway : headways) {
            stats = stats.plus(headway.seconds());
        }
        return stats;
    }

    /** These sums with one more headway. */
    public WaitStats plus(long seconds) {
        if (seconds < 0) {
            throw new IllegalArgumentException("a headway cannot be negative");
        }
        return new WaitStats(headways + 1, sumSeconds + seconds, Math.addExact(sumSquares, seconds * seconds),
                Math.max(maxSeconds, seconds));
    }

    /** The sums over both sets of headways. */
    public WaitStats plus(WaitStats other) {
        return new WaitStats(headways + other.headways, sumSeconds + other.sumSeconds,
                Math.addExact(sumSquares, other.sumSquares), Math.max(maxSeconds, other.maxSeconds));
    }

    /** The average wait in seconds of a passenger arriving at random; empty with no time between buses. */
    public OptionalDouble averageWaitSeconds() {
        return sumSeconds == 0 ? OptionalDouble.empty() : OptionalDouble.of(sumSquares / (2.0 * sumSeconds));
    }

    /** The mean headway in seconds; empty without headways. */
    public OptionalDouble meanHeadwaySeconds() {
        return headways == 0 ? OptionalDouble.empty() : OptionalDouble.of((double) sumSeconds / headways);
    }

    /**
     * Excess wait: how much longer the average wait is than the timetable promises, with these as the actual
     * headways. Negative when service beat the timetable. Empty if either wait is.
     */
    public OptionalDouble excessOver(WaitStats scheduled) {
        OptionalDouble actual = averageWaitSeconds();
        OptionalDouble planned = scheduled.averageWaitSeconds();
        return actual.isEmpty() || planned.isEmpty() ? OptionalDouble.empty()
                : OptionalDouble.of(actual.getAsDouble() - planned.getAsDouble());
    }
}
