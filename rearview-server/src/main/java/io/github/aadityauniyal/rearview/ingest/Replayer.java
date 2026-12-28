package io.github.aadityauniyal.rearview.ingest;

import io.github.aadityauniyal.rearview.feed.FeedFormatException;
import io.github.aadityauniyal.rearview.record.RecordedSnapshot;
import java.io.IOException;
import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Feeds recorded or simulated snapshots through an {@link Ingester} at a chosen speed, so a day of real traffic
 * can be replayed into any store and the benchmarks see the feed's real rhythm.
 *
 * <p>At speed 1 snapshots arrive as far apart as they were fetched; at speed 10, ten times closer; at speed 0,
 * as fast as the store takes them. Waits are measured from the start of the replay, not from the previous
 * snapshot, so time spent ingesting does not add up into drift. Snapshots that are not GTFS-Realtime are counted
 * and skipped, as the poller would have; a failed write stops the replay.
 */
public final class Replayer {

    /** Waits; replaced in tests so they need not sleep. */
    public interface Sleeper {
        void sleepNanos(long nanos) throws InterruptedException;
    }

    /**
     * @param snapshots   snapshots offered
     * @param unparseable snapshots that were not GTFS-Realtime
     * @param written     pings stored
     * @param unchanged   pings skipped because their vehicle had already reported that time
     * @param elapsed     time the replay took
     */
    public record Stats(long snapshots, long unparseable, long written, long unchanged, Duration elapsed) {

        /** Pings stored per second of replay. */
        public double pingsPerSecond() {
            double seconds = elapsed.toNanos() / 1e9;
            return seconds == 0 ? 0 : written / seconds;
        }
    }

    private final Ingester ingester;
    private final double speed;
    private final LongSupplier nanoTime;
    private final Sleeper sleeper;
    private long startNanos = -1;
    private long firstFetchMillis;
    private long snapshots;
    private long unparseable;
    private long written;
    private long unchanged;

    public Replayer(Ingester ingester, double speed) {
        this(ingester, speed, System::nanoTime, nanos -> Thread.sleep(nanos / 1_000_000, (int) (nanos % 1_000_000)));
    }

    public Replayer(Ingester ingester, double speed, LongSupplier nanoTime, Sleeper sleeper) {
        if (!(speed >= 0) || Double.isInfinite(speed)) {
            throw new IllegalArgumentException("speed must be 0 (as fast as possible) or positive");
        }
        this.ingester = ingester;
        this.speed = speed;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    /** Ingests one snapshot, first waiting until its time in the replay comes. */
    public void accept(RecordedSnapshot snapshot) throws IOException {
        long fetched = snapshot.fetchedAt().toEpochMilli();
        if (startNanos < 0) {
            startNanos = nanoTime.getAsLong();
            firstFetchMillis = fetched;
        } else if (speed > 0) {
            long due = startNanos + (long) ((fetched - firstFetchMillis) * 1_000_000 / speed);
            long wait = due - nanoTime.getAsLong();
            if (wait > 0) {
                try {
                    sleeper.sleepNanos(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("replay interrupted", e);
                }
            }
        }
        snapshots++;
        try {
            IngestResult result = ingester.ingest(snapshot.fetchedAt(), snapshot.bytes());
            written += result.written();
            unchanged += result.unchanged();
        } catch (FeedFormatException e) {
            unparseable++;
        }
    }

    public Stats stats() {
        long elapsed = startNanos < 0 ? 0 : nanoTime.getAsLong() - startNanos;
        return new Stats(snapshots, unparseable, written, unchanged, Duration.ofNanos(elapsed));
    }
}
