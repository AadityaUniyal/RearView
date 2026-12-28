package io.github.aadityauniyal.rearview.health;

/**
 * Counts durations in whole seconds from 0 up to a ceiling, with one bucket for everything above it, so a day of
 * pings from a whole city takes constant memory and percentiles are exact to the second.
 */
final class SecondsHistogram {

    private final long[] counts;
    private long over;
    private long total;

    SecondsHistogram(int ceilingSeconds) {
        counts = new long[ceilingSeconds + 1];
    }

    void add(long seconds) {
        if (seconds < 0) {
            throw new IllegalArgumentException("negative duration " + seconds);
        }
        total++;
        if (seconds >= counts.length) {
            over++;
        } else {
            counts[(int) seconds]++;
        }
    }

    long count() {
        return total;
    }

    /** Values above the ceiling. */
    long over() {
        return over;
    }

    /**
     * The smallest value with at least the given share of values at or below it, or -1 if empty. A percentile
     * that falls above the ceiling is reported as the ceiling plus one.
     */
    long percentile(double share) {
        if (total == 0) {
            return -1;
        }
        long needed = Math.max(1, (long) Math.ceil(share * total));
        long seen = 0;
        for (int s = 0; s < counts.length; s++) {
            seen += counts[s];
            if (seen >= needed) {
                return s;
            }
        }
        return counts.length;
    }
}
