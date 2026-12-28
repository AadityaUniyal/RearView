package io.github.aadityauniyal.rearview.core;

import java.io.Closeable;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.OptionalLong;
import java.util.SortedMap;

/**
 * Where arrivals and hourly summaries are kept, with the watermark that says which hours are finished.
 *
 * <p>Arrivals and summaries are written an hour at a time, and writing an hour again replaces what it held:
 * recomputing an hour after late pings must not leave the old arrivals beside the new ones, or a bus would seem to
 * arrive twice. Time ranges are half-open, {@code [from, to)}, in ms since 1970.
 */
public interface ReliabilityStore extends Closeable {

    /**
     * Replaces one hour of one feed, as one atomic write: removes every arrival and summary the hour held, stores
     * these, and moves the watermark to the hour's end unless it is already later. Every arrival must lie in the
     * hour and every summary must be for it.
     */
    default void finishHour(int feed, long hourStartMillis, List<StopArrival> arrivals,
            List<HourlySummary> summaries) throws IOException {
        finishHour(feed, hourStartMillis, arrivals, summaries, OptionalLong.empty());
    }

    /**
     * As {@link #finishHour(int, long, List, List)}, and also removes the hour's late mark in the same write if
     * the mark still has the value {@code lateMark}. A mark set again since that value was read stays, so pings
     * that arrived during the recomputation are not forgotten.
     */
    void finishHour(int feed, long hourStartMillis, List<StopArrival> arrivals, List<HourlySummary> summaries,
            OptionalLong lateMark) throws IOException;

    /** Marks finished hours for recomputation, each with a new mark value, in one write. */
    void markLate(int feed, Collection<Long> hourStarts) throws IOException;

    /** The hours marked for recomputation, earliest first, with each mark's value. */
    SortedMap<Long, Long> lateHours(int feed) throws IOException;

    /** Arrivals at a stop on a route, all directions, oldest first. */
    List<StopArrival> arrivals(int feed, String routeId, String stopId, long fromMillis, long toMillis)
            throws IOException;

    /**
     * Summaries of a stop on a route for hours starting in the range, by hour and then direction. Hours start on
     * the hour of the feed's local time; see {@link HourlySummary#QUARTER_HOUR_MILLIS}.
     */
    List<HourlySummary> summaries(int feed, String routeId, String stopId, long fromMillis, long toMillis)
            throws IOException;

    /** The end of the latest finished hour: every later hour is still open. Empty before the first. */
    OptionalLong watermark(int feed) throws IOException;

    /** Notes when a snapshot of the feed was stored, so a later start can tell how long polling stopped. */
    void snapshotStored(int feed, long fetchedAtMillis) throws IOException;

    /** When a snapshot of the feed was last stored. Empty if none has been noted. */
    OptionalLong lastSnapshot(int feed) throws IOException;

    /** Checks that an hour's write holds only what belongs to it. */
    static void checkHour(int feed, long hourStartMillis, List<StopArrival> arrivals, List<HourlySummary> summaries) {
        if (hourStartMillis < 0 || hourStartMillis % HourlySummary.QUARTER_HOUR_MILLIS != 0) {
            throw new IllegalArgumentException("not the start of an hour: " + hourStartMillis);
        }
        for (StopArrival arrival : arrivals) {
            if (arrival.feed() != feed || arrival.arrivalMillis() < hourStartMillis
                    || arrival.arrivalMillis() >= hourStartMillis + HourlySummary.HOUR_MILLIS) {
                throw new IllegalArgumentException("arrival outside the hour or the feed: " + arrival);
            }
        }
        for (HourlySummary summary : summaries) {
            if (summary.feed() != feed || summary.hourStartMillis() != hourStartMillis) {
                throw new IllegalArgumentException("summary of another hour or feed: " + summary);
            }
        }
    }
}
