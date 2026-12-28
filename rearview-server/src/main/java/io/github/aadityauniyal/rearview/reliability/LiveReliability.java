package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.LateHours;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.Supplier;

/**
 * One feed's wait figures, made while it is polled: each hour is finished once it is due, and hours that late
 * pings changed are summarized again.
 *
 * <p>A gap in polling, from a server that was stopped or a feed that was paused, would otherwise look like the
 * buses stopped: the first bus after it closes a headway that opened before it. So when polling starts more than
 * {@link #SHORT_GAP} after the feed's last stored snapshot, the hours from the watermark up to the end of the
 * starting hour are finished with no figures, and so are the hours after it whose headways could reach back past
 * the gap ({@link HourlySummarizer#maxGap()}). The view then shows no figures for those hours rather than wrong
 * ones. A shorter gap, such as a quick restart, is left alone: buses report every few seconds and arrivals between
 * pings are interpolated. A feed polled for the first time starts with its first whole hour.
 */
public final class LiveReliability {

    /** A stop in polling shorter than this is not treated as a gap. */
    public static final Duration SHORT_GAP = Duration.ofMinutes(5);

    private static final long HOUR = HourlySummary.HOUR_MILLIS;

    private final int feed;
    private final ReliabilityStore store;
    private final Clock clock;
    private final HourlySummarizer summarizer;
    private long firstHour = -1;

    public LiveReliability(int feed, PingStore pings, ReliabilityStore store, Supplier<StaticGtfs> timetable,
            Clock clock) {
        this(feed, store, clock, HourlySummarizer.withDefaults(feed, pings, store, timetable));
    }

    LiveReliability(int feed, ReliabilityStore store, Clock clock, HourlySummarizer summarizer) {
        this.feed = feed;
        this.store = store;
        this.clock = clock;
        this.summarizer = summarizer;
    }

    /** What the feed's ingester tells about late pings, so their hours are summarized again. */
    public LateHours lateHours() {
        return new LateHourMarker(feed, store, summarizer::hourOf);
    }

    /** Call when polling starts, after the timetable has loaded: decides where figures start. */
    public synchronized void start() throws IOException {
        long now = clock.instant().toEpochMilli();
        long thisHour = summarizer.hourOf(now);
        OptionalLong watermark = store.watermark(feed);
        OptionalLong last = store.lastSnapshot(feed);
        firstHour = thisHour + HOUR;
        if (watermark.isEmpty()) {
            // Nothing finished yet, so no earlier arrival can be read across the gap.
            summarizer.skip(0, 0);
            return;
        }
        boolean gap = last.isEmpty() || now - last.getAsLong() >= SHORT_GAP.toMillis();
        if (!gap) {
            summarizer.skip(0, 0);
            return;
        }
        long gapStart = watermark.getAsLong();
        long hoursAcross = (summarizer.maxGap().toMillis() + HOUR - 1) / HOUR;
        long resume = Math.max(thisHour + HOUR, gapStart + hoursAcross * HOUR);
        summarizer.skip(gapStart, resume);
    }

    /** Call after each snapshot is stored. */
    public void snapshotStored(Instant fetchedAt) throws IOException {
        store.snapshotStored(feed, fetchedAt.toEpochMilli());
    }

    /** Recomputes late hours, then finishes the hours now due. Returns what each hour wrote. */
    public synchronized List<HourlySummarizer.Result> run() throws IOException {
        if (firstHour < 0) {
            throw new IllegalStateException("start() first");
        }
        return summarizer.run(clock.instant(), firstHour);
    }

    /** The end of the last finished hour, if any. */
    public OptionalLong watermark() throws IOException {
        return store.watermark(feed);
    }
}
