package io.github.aadityauniyal.rearview.bench;

import io.github.aadityauniyal.rearview.core.SedimentPingStore;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.ingest.Replayer;
import io.github.aadityauniyal.rearview.record.RecordingReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/**
 * One benchmark run: a recorded feed replayed into one store through the same ingest RearView runs, then the
 * queries its pages make, asked at random of the data just written.
 *
 * <p>The replay times each snapshot's write. At a positive speed the snapshots come as far apart as they were
 * fetched, divided by the speed, so the run shows whether the store keeps up with a feed that fast; at speed 0
 * they come as fast as the store takes them, which gives its most pings per second. The queries come after the
 * last write is synced, one at a time, so each is timed alone:
 *
 * <ul>
 *   <li>a bus's track over an hour, as the replay page and arrival detection read it;</li>
 *   <li>a route's pings over a quarter of an hour, from every bus on it, as the replay page reads them.</li>
 * </ul>
 */
public final class ReplayRun {

    /** The feed number the pings are stored under. */
    public static final int FEED = 1;

    static final long TRACK_SPAN_MILLIS = 3_600_000;
    static final long ROUTE_SPAN_MILLIS = 900_000;
    static final int TRACK_LIMIT = 10_000;
    static final int ROUTE_LIMIT = 100_000;

    /**
     * @param keptUp      at a positive speed, whether the replay took no more than 5% longer than the recording
     *                    divided by the speed; always true at speed 0
     * @param trackPings  pings the track queries returned in all, which shows they found data
     * @param routePings  the same for the route queries
     * @param diskBytes   what the store took on disk after the last sync; -1 for a store with no disk
     * @param engine      Sediment's own counters after the queries (amplification, flushes, compactions, stalls);
     *                    empty for the other stores
     */
    public record Result(StoreKind store, double speed, long snapshots, long pings, double seconds, boolean keptUp,
            Latencies writes, Latencies tracks, Latencies routes, long trackPings, long routePings, long diskBytes,
            String engine) {

        public double pingsPerSecond() {
            return seconds == 0 ? 0 : pings / seconds;
        }
    }

    private ReplayRun() {
    }

    /** Replays {@code feedDirectory} into the opened store, which this closes, and runs {@code queries} of each. */
    /** How much longer than the paced recording a replay may take and still count as keeping up. */
    static final double KEPT_UP_SLACK = 1.05;

    /**
     * Whether a replay that took {@code seconds} kept up with a recording that spanned {@code recordedSeconds},
     * played at {@code speed}: no more than 5% longer than the recording divided by the speed. At speed 0 there is
     * no pace to keep, so it always did.
     */
    static boolean keptUp(double seconds, double recordedSeconds, double speed) {
        return speed == 0 || seconds <= recordedSeconds / speed * KEPT_UP_SLACK;
    }

    public static Result run(StoreKind kind, StoreKind.Opened opened, Path feedDirectory, double speed, int queries,
            long seed) throws IOException {
        TimedPingStore store = new TimedPingStore(opened.store());
        try (store) {
            Replayer replayer = new Replayer(new Ingester(store, FEED), speed);
            long[] fetched = {Long.MAX_VALUE, Long.MIN_VALUE};
            try {
                RecordingReader.readFeed(feedDirectory, snapshot -> {
                    long at = snapshot.fetchedAt().toEpochMilli();
                    fetched[0] = Math.min(fetched[0], at);
                    fetched[1] = Math.max(fetched[1], at);
                    try {
                        replayer.accept(snapshot);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
            store.sync();
            Replayer.Stats stats = replayer.stats();
            if (stats.written() == 0) {
                throw new IllegalArgumentException("the recording in " + feedDirectory + " holds no pings to replay");
            }
            double seconds = stats.elapsed().toNanos() / 1e9;
            boolean keptUp = keptUp(seconds, (fetched[1] - fetched[0]) / 1000.0, speed);

            Random random = new Random(seed);
            List<String> vehicles = store.vehicles();
            List<String> routes = store.routes();
            Latencies tracks = new Latencies();
            Latencies routeTimes = new Latencies();
            long trackPings = 0;
            long routePings = 0;
            for (int i = 0; i < queries; i++) {
                long from = start(random, store.firstMillis(), store.lastMillis(), TRACK_SPAN_MILLIS);
                String vehicle = vehicles.get(random.nextInt(vehicles.size()));
                long begin = System.nanoTime();
                trackPings += store.vehicleTrack(FEED, vehicle, from, from + TRACK_SPAN_MILLIS, TRACK_LIMIT).size();
                tracks.add(System.nanoTime() - begin);
                if (!routes.isEmpty()) {
                    from = start(random, store.firstMillis(), store.lastMillis(), ROUTE_SPAN_MILLIS);
                    String route = routes.get(random.nextInt(routes.size()));
                    begin = System.nanoTime();
                    routePings += store.routePings(FEED, route, from, from + ROUTE_SPAN_MILLIS, ROUTE_LIMIT).size();
                    routeTimes.add(System.nanoTime() - begin);
                }
            }
            String engine = opened.store() instanceof SedimentPingStore sediment
                    ? sediment.engine().stats().toString() : "";
            return new Result(kind, speed, stats.snapshots(), stats.written(), seconds, keptUp, store.writes(), tracks,
                    routeTimes, trackPings, routePings, opened.diskBytes(), engine);
        }
    }

    /** A random start for a window of {@code span} inside the data, or its first time if the data is shorter. */
    static long start(Random random, long first, long last, long span) {
        long room = last - first - span;
        return room <= 0 ? first : first + (long) (random.nextDouble() * room);
    }
}
