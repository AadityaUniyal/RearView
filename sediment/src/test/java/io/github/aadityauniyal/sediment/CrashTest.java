package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Crashes the simulated disk at random points and checks what the database comes back with. Memtables, levels and
 * files are small, so most runs flush and compact many times, and crashes land before, after and inside flushes
 * and compactions.
 *
 * <ul>
 *   <li>{@link SyncMode#EVERY_BATCH}: exactly every write that returned. Nothing lost, nothing invented.</li>
 *   <li>{@link SyncMode#NONE}: the state after some prefix of the writes, no older than the last
 *       {@code sync()}. Writes are never mixed or reordered.</li>
 * </ul>
 */
class CrashTest {

    static final int SEEDS = 300;
    static final int STEPS = 120;

    /**
     * Small memtables, level-0 triggers, levels and table files, so that runs flush and compact at every level, and
     * a clock that moves a minute each time it is read, so that files also get rewritten for their age. All of it
     * runs in the writing thread, so every run is repeatable.
     */
    static Options flushOften(Workload workload, SyncMode mode) {
        AtomicLong reads = new AtomicLong();
        Clock ticking = new Clock() {
            @Override
            public Instant instant() {
                return Instant.ofEpochSecond(1_800_000_000L + 60 * reads.getAndIncrement());
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                throw new UnsupportedOperationException();
            }
        };
        return Options.defaults()
                .withSyncMode(mode)
                .withMemtableBytes(256 + workload.random.nextInt(2048))
                .withLevelZeroCompactionTrigger(2 + workload.random.nextInt(3))
                .withTargetFileBytes(512 + workload.random.nextInt(2048))
                .withLevelOneBytes(1024 + workload.random.nextInt(4096))
                .withLevelSizeMultiplier(2 + workload.random.nextInt(3))
                .withMaxFileAge(Duration.ofHours(2))
                .withClock(ticking)
                .withBackgroundWork(false);
    }

    @Test
    void everyBatchModeKeepsEveryAcknowledgedWrite() throws IOException {
        for (long seed = 0; seed < SEEDS; seed++) {
            SimStorage storage = new SimStorage(seed);
            String failure = checkEveryBatchMode(storage, storage, new Workload(seed));
            if (failure != null) {
                fail(failure);
            }
        }
    }

    @Test
    void noneModeRecoversAnInOrderPrefixNoOlderThanTheLastSync() throws IOException {
        for (long seed = 0; seed < SEEDS; seed++) {
            Workload workload = new Workload(seed);
            SimStorage storage = new SimStorage(seed);
            Options options = flushOften(workload, SyncMode.NONE);

            List<TreeMap<byte[], byte[]>> history = new ArrayList<>();
            history.add(Workload.newModel());
            int synced = 0;
            int crashes = 0;
            Sediment db = Sediment.open(storage, options);
            for (int step = 0; step < STEPS; step++) {
                int choice = workload.random.nextInt(100);
                if (choice < 85) {
                    WriteBatch batch = workload.batch();
                    db.write(batch);
                    TreeMap<byte[], byte[]> next = new TreeMap<>(history.get(history.size() - 1));
                    Workload.apply(batch, next);
                    history.add(next);
                } else if (choice < 93) {
                    db.sync();
                    synced = history.size() - 1;
                } else {
                    storage.crash();
                    crashes++;
                    db = Sediment.open(storage, options);

                    TreeMap<byte[], byte[]> recovered = null;
                    for (int k = history.size() - 1; k >= synced; k--) {
                        if (Workload.sameContents(db, history.get(k), workload.keys)) {
                            recovered = history.get(k);
                            break;
                        }
                    }
                    if (recovered == null) {
                        fail("seed " + seed + ", step " + step + ": state after crash " + crashes
                                + " matches no prefix of the writes since the last sync");
                    }
                    // Recovery makes what it replayed durable, so the recovered state is the new baseline.
                    history.clear();
                    history.add(recovered);
                    synced = 0;
                }
            }
            db.close();
        }
    }

    /**
     * Crashes in the middle of the engine's own work: inside a write, a log switch, a flush or an open. A write
     * that throws because of the crash may or may not have happened, so either outcome is accepted for it; every
     * write that returned must survive.
     */
    @Test
    void crashesDuringWritesFlushesAndOpensKeepEveryAcknowledgedWrite() throws IOException {
        int crashes = 0;
        int crashesInFlush = 0;
        int crashesInCompaction = 0;
        for (long seed = 0; seed < SEEDS; seed++) {
            Workload workload = new Workload(seed);
            SimStorage disk = new SimStorage(seed);
            Options options = flushOften(workload, SyncMode.EVERY_BATCH);
            TreeMap<byte[], byte[]> model = Workload.newModel();
            Sediment db = openThroughCrashes(disk, options, workload);
            for (int step = 0; step < STEPS; step++) {
                if (workload.random.nextInt(10) == 0) {
                    disk.crashAfter(1 + workload.random.nextInt(40));
                }
                WriteBatch batch = workload.batch();
                try {
                    db.write(batch);
                    Workload.apply(batch, model);
                    continue;
                } catch (IOException e) {
                    if (!isPowerCut(e)) {
                        throw new AssertionError("seed " + seed + ", step " + step + ": write failed", e);
                    }
                    crashes++;
                    if (landedIn(e, "writeLevelZeroTable")) {
                        crashesInFlush++;
                    }
                    if (landedIn(e, "Compactor") || landedIn(e, "retire")) {
                        crashesInCompaction++;
                    }
                }
                TreeMap<byte[], byte[]> withBatch = new TreeMap<>(model);
                Workload.apply(batch, withBatch);
                try {
                    db = openThroughCrashes(disk, options, workload);
                } catch (CorruptionException e) {
                    fail("seed " + seed + ", step " + step + ": reopen after a crash failed: " + e.getMessage());
                }
                if (Workload.sameContents(db, withBatch, workload.keys)) {
                    model = withBatch;
                } else if (!Workload.sameContents(db, model, workload.keys)) {
                    fail("seed " + seed + ", step " + step + ": acknowledged writes missing or wrong after a crash");
                }
            }
            disk.disarm();
            db.close();
        }
        // Guards the test itself: the crashes must land, some inside flushes and some inside compactions.
        assertTrue(crashes > SEEDS / 2, "only " + crashes + " crashes");
        assertTrue(crashesInFlush > 0, "no crash landed inside a flush");
        assertTrue(crashesInCompaction > SEEDS / 10, "only " + crashesInCompaction + " crashes inside compactions");
    }

    /** Opens the database, sometimes with a crash armed to land during the open itself; then opens it again. */
    private static Sediment openThroughCrashes(SimStorage disk, Options options, Workload workload)
            throws IOException {
        if (workload.random.nextInt(3) == 0) {
            disk.crashAfter(1 + workload.random.nextInt(12));
        }
        try {
            return Sediment.open(disk, options);
        } catch (IOException e) {
            if (!isPowerCut(e)) {
                throw e;
            }
            return Sediment.open(disk, options);
        }
    }

    /** Whether the power cut behind {@code e} happened inside a class or method whose name contains {@code name}. */
    private static boolean landedIn(Throwable e, String name) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SimStorage.PowerCut) {
                for (StackTraceElement frame : t.getStackTrace()) {
                    if (frame.getClassName().contains(name) || frame.getMethodName().contains(name)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isPowerCut(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SimStorage.PowerCut) {
                return true;
            }
        }
        return false;
    }

    @Test
    void crashesActuallyLoseUnsyncedData() throws IOException {
        // Guards the test itself: if crashes never lost anything, the checks above would prove nothing.
        int lost = 0;
        for (long seed = 0; seed < 50; seed++) {
            SimStorage storage = new SimStorage(seed);
            Sediment db = Sediment.open(storage, Options.defaults().withSyncMode(SyncMode.NONE));
            db.put(new byte[] {1}, new byte[] {1});
            storage.crash();
            try (Sediment reopened = Sediment.open(storage, Options.defaults())) {
                if (reopened.get(new byte[] {1}) == null) {
                    lost++;
                }
            }
        }
        assertTrue(lost > 0);
    }

    /**
     * Runs a seeded workload with random crashes in {@link SyncMode#EVERY_BATCH} and returns a description of the
     * first broken guarantee, or {@code null} if every check passed. The database runs on {@code storage}, which
     * may wrap {@code disk}; crashes are applied to {@code disk}.
     */
    static String checkEveryBatchMode(Storage storage, SimStorage disk, Workload workload) throws IOException {
        TreeMap<byte[], byte[]> model = Workload.newModel();
        Options options = flushOften(workload, SyncMode.EVERY_BATCH);
        int step = 0;
        try {
            Sediment db = Sediment.open(storage, options);
            for (; step < STEPS; step++) {
                if (workload.random.nextInt(100) < 90) {
                    WriteBatch batch = workload.batch();
                    db.write(batch);
                    Workload.apply(batch, model);
                } else {
                    disk.crash();
                    db = Sediment.open(storage, options);
                    if (!Workload.sameContents(db, model, workload.keys)) {
                        return "seed " + workload.seed + ", step " + step
                                + ": acknowledged writes missing or wrong after a crash";
                    }
                }
            }
            db.close();
        } catch (IOException e) {
            // Damage found on reopen, on a read or by a compaction is still a broken guarantee: acknowledged
            // writes cannot be read back.
            return "seed " + workload.seed + ", step " + step + ": " + e;
        }
        return null;
    }
}
