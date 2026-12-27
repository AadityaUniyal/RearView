package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Crashes the simulated disk at random points and checks what the database comes back with.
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
            Options options = Options.defaults().withSyncMode(SyncMode.NONE);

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
        Sediment db = Sediment.open(storage, Options.defaults());
        for (int step = 0; step < STEPS; step++) {
            if (workload.random.nextInt(100) < 90) {
                WriteBatch batch = workload.batch();
                db.write(batch);
                Workload.apply(batch, model);
            } else {
                disk.crash();
                try {
                    db = Sediment.open(storage, Options.defaults());
                } catch (CorruptionException e) {
                    // Detected damage is still a broken guarantee: acknowledged writes cannot be read back.
                    return "seed " + workload.seed + ", step " + step + ": reopen after a crash failed: "
                            + e.getMessage();
                }
                if (!Workload.sameContents(db, model, workload.keys)) {
                    return "seed " + workload.seed + ", step " + step
                            + ": acknowledged writes missing or wrong after a crash";
                }
            }
        }
        db.close();
        return null;
    }
}
