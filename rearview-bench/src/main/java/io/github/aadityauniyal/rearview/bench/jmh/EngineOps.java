package io.github.aadityauniyal.rearview.bench.jmh;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.SedimentPingStore;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.SyncMode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Whole operations on a real Sediment on disk, run as RearView runs it ({@link SyncMode#NONE}), holding one
 * hour of {@value #BUSES} buses polled every 10 s, written the way ingest writes them: one batch per poll.
 *
 * <p>Writes keep adding later polls to the same database, so they pay for flushes and compaction as they would in
 * use. Reads ask for keys and hours the setup wrote, so most have to be found in table files, not in memory. Each
 * runs with no block cache, Sediment's default and a cache that holds most of the data.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 5)
@Measurement(iterations = 5, time = 5)
@Fork(2)
@State(Scope.Thread)
public class EngineOps {

    static final int BUSES = 1_000;
    /** Polls in an hour, 10 s apart. */
    static final int POLLS = 360;
    /** Buses in one write: a feed's snapshot of a small city. */
    static final int SNAPSHOT = 100;

    /** Sediment's block cache in MiB; 0 turns it off. */
    @Param({"0", "8", "32"})
    int blockCacheMB = 8;

    Path directory;
    Sediment db;
    SedimentPingStore store;
    /** The next poll the write benchmark adds, after the hour the setup wrote. */
    int nextPoll = POLLS;
    int nextBus;
    private int next;

    @Setup(Level.Trial)
    public void setUp() throws IOException {
        directory = Files.createTempDirectory("sediment-jmh");
        db = Sediment.open(directory, Options.defaults().withSyncMode(SyncMode.NONE)
                .withBlockCacheBytes((long) blockCacheMB << 20));
        store = new SedimentPingStore(db);
        List<Ping> poll = new ArrayList<>(BUSES);
        for (int n = 0; n < POLLS; n++) {
            poll.clear();
            for (int bus = 0; bus < BUSES; bus++) {
                poll.add(SyntheticPings.ping(bus, n));
            }
            store.write(poll);
        }
    }

    @TearDown(Level.Trial)
    public void tearDown() throws IOException {
        store.close();
        try (Stream<Path> files = Files.walk(directory)) {
            files.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }

    int nextIndex(int length) {
        int i = next++ % length;
        if (next == Integer.MAX_VALUE) {
            next = 0;
        }
        return i;
    }

    /** One snapshot's write: {@value #SNAPSHOT} pings, each under its bus key and its route key, in one batch. */
    @Benchmark
    public int writeSnapshot() throws IOException {
        List<Ping> pings = new ArrayList<>(SNAPSHOT);
        for (int i = 0; i < SNAPSHOT; i++) {
            pings.add(SyntheticPings.ping(nextBus, nextPoll));
            if (++nextBus == BUSES) {
                nextBus = 0;
                nextPoll++;
            }
        }
        store.write(pings);
        return pings.size();
    }

    /** One stored ping read back by its exact key. */
    @Benchmark
    public byte[] getHit() throws IOException {
        int i = nextIndex(BUSES * POLLS);
        Ping ping = SyntheticPings.ping(i % BUSES, i / BUSES);
        return db.get(Keys.vehiclePing(ping.feed(), ping.vehicleId(), ping.timestampMillis()));
    }

    /** A bus the database never saw: the Bloom filters answer for most files without reading them. */
    @Benchmark
    public byte[] getMiss() throws IOException {
        int i = nextIndex(BUSES * POLLS);
        return db.get(Keys.vehiclePing(SyntheticPings.FEED, SyntheticPings.vehicle(BUSES + i % BUSES),
                SyntheticPings.START_MILLIS + i / BUSES * SyntheticPings.POLL_MILLIS));
    }

    /** One bus's track over 15 minutes, 90 pings, decoded: what the replay page asks for. */
    @Benchmark
    public List<Ping> vehicleTrack() throws IOException {
        int i = nextIndex(BUSES * 4);
        long from = SyntheticPings.START_MILLIS + (i / BUSES) * 90 * SyntheticPings.POLL_MILLIS;
        return store.vehicleTrack(SyntheticPings.FEED, SyntheticPings.vehicle(i % BUSES), from,
                from + 90 * SyntheticPings.POLL_MILLIS, 10_000);
    }

    /** One route's pings over 15 minutes, every bus on it, decoded: what the route page asks for. */
    @Benchmark
    public List<Ping> routeWindow() throws IOException {
        int i = nextIndex(SyntheticPings.ROUTES * 4);
        long from = SyntheticPings.START_MILLIS + (i / SyntheticPings.ROUTES) * 90 * SyntheticPings.POLL_MILLIS;
        return store.routePings(SyntheticPings.FEED, "R" + i % SyntheticPings.ROUTES, from,
                from + 90 * SyntheticPings.POLL_MILLIS, 100_000);
    }
}
