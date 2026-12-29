package io.github.aadityauniyal.rearview.health;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A running feed's health over the period under way and the whole one before it, so a server that runs for weeks
 * measures its recent snapshots without keeping a meter for all of them. Periods follow one another from when the
 * window was made; a period with no snapshot in it is skipped over. Safe to use from several threads.
 */
public final class HealthWindow {

    /** @param to the end of the period, or the time asked for while it is still under way */
    public record Period(Instant from, Instant to, boolean complete, FeedHealth health) {
    }

    private final Duration length;
    private Instant currentFrom;
    private FeedHealthMeter current = new FeedHealthMeter();
    private Instant previousFrom;
    private FeedHealthMeter previous;

    public HealthWindow(Instant start, Duration length) {
        if (length.isNegative() || length.isZero()) {
            throw new IllegalArgumentException("a period must be longer than zero");
        }
        this.currentFrom = Objects.requireNonNull(start);
        this.length = length;
    }

    /** Adds one fetched snapshot, moving to a new period first if the one under way has ended. */
    public synchronized void add(Instant fetchedAt, byte[] bytes) {
        roll(fetchedAt);
        current.add(fetchedAt, bytes);
    }

    /**
     * The period under way, then the one before it if there was one, measured as of {@code now}. Live trip ids are
     * matched against {@code gtfs} if a timetable is given.
     */
    public synchronized List<Period> periods(Instant now, Optional<StaticGtfs> gtfs) {
        roll(now);
        List<Period> periods = new ArrayList<>(2);
        periods.add(new Period(currentFrom, now.isBefore(currentFrom) ? currentFrom : now, false,
                current.result(gtfs)));
        if (previous != null) {
            periods.add(new Period(previousFrom, previousFrom.plus(length), true, previous.result(gtfs)));
        }
        return periods;
    }

    private void roll(Instant at) {
        Instant end = currentFrom.plus(length);
        if (at.isBefore(end)) {
            return;
        }
        // The period just ended becomes the previous one; if a whole period went by with nothing, it is the empty one.
        long periodsGone = Duration.between(currentFrom, at).dividedBy(length);
        if (periodsGone == 1) {
            previous = current;
            previousFrom = currentFrom;
        } else {
            previous = new FeedHealthMeter();
            previousFrom = currentFrom.plus(length.multipliedBy(periodsGone - 1));
        }
        current = new FeedHealthMeter();
        currentFrom = currentFrom.plus(length.multipliedBy(periodsGone));
    }
}
