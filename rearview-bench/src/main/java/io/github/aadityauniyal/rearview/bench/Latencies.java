package io.github.aadityauniyal.rearview.bench;

import java.util.Arrays;

/**
 * Every timing of one kind of operation, kept whole so percentiles are exact rather than read off buckets. A run
 * takes at most some hundreds of thousands, a few megabytes.
 */
public final class Latencies {

    private long[] nanos = new long[1024];
    private int count;
    private boolean sorted = true;

    public synchronized void add(long elapsedNanos) {
        if (elapsedNanos < 0) {
            throw new IllegalArgumentException("a time taken cannot be negative");
        }
        if (count == nanos.length) {
            nanos = Arrays.copyOf(nanos, count * 2);
        }
        nanos[count++] = elapsedNanos;
        sorted = false;
    }

    public synchronized int count() {
        return count;
    }

    /**
     * The smallest timing that at least {@code fraction} of them are at or under (nearest rank), in nanoseconds;
     * -1 with none.
     */
    public synchronized long percentile(double fraction) {
        if (!(fraction > 0 && fraction <= 1)) {
            throw new IllegalArgumentException("fraction must be in (0, 1]");
        }
        if (count == 0) {
            return -1;
        }
        if (!sorted) {
            Arrays.sort(nanos, 0, count);
            sorted = true;
        }
        int rank = (int) Math.ceil(fraction * count);
        return nanos[Math.max(0, rank - 1)];
    }

    public synchronized long max() {
        return percentile(1);
    }

    /** The median, p99 and max, in microseconds, as {@code 120 / 950 / 4100 us}. */
    public String summary() {
        if (count() == 0) {
            return "none";
        }
        return micros(percentile(0.5)) + " / " + micros(percentile(0.99)) + " / " + micros(max()) + " us";
    }

    static String micros(long nanos) {
        return String.valueOf(Math.round(nanos / 1000.0));
    }
}
