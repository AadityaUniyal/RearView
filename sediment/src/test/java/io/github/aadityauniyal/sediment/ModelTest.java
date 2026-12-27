package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Random operations against Sediment and against a {@link TreeMap}: after every step, both must agree. Reopening
 * the database in between checks that recovery rebuilds exactly the same state. A failure message names the seed,
 * which replays the run exactly.
 */
class ModelTest {

    private static final int SEEDS = 200;
    private static final int STEPS = 300;

    @TempDir
    Path dir;

    @Test
    void agreesWithASortedMapAcrossReopens() throws IOException {
        for (long seed = 0; seed < SEEDS; seed++) {
            run(new Workload(seed), new SimStorage(seed), STEPS);
        }
    }

    @Test
    void agreesOnRealDisk() throws IOException {
        for (long seed = 0; seed < 3; seed++) {
            run(new Workload(seed), new io.github.aadityauniyal.sediment.storage.DiskStorage(
                    dir.resolve("db" + seed)), 100);
        }
    }

    private static void run(Workload workload, Storage storage, int steps) throws IOException {
        TreeMap<byte[], byte[]> model = Workload.newModel();
        Options options = workload.random.nextBoolean()
                ? Options.defaults()
                : Options.defaults().withSyncMode(SyncMode.NONE);
        // Small memtables so that most runs flush several tables and read across them. Flushing in the writing
        // thread keeps each seed repeatable.
        options = options.withMemtableBytes(256 + workload.random.nextInt(4096)).withBackgroundFlush(false);
        Sediment db = Sediment.open(storage, options);
        try {
            for (int step = 0; step < steps; step++) {
                int choice = workload.random.nextInt(100);
                if (choice < 40) {
                    byte[] key = workload.key();
                    byte[] value = workload.value();
                    db.put(key, value);
                    model.put(key, value);
                } else if (choice < 55) {
                    byte[] key = workload.key();
                    db.delete(key);
                    model.remove(key);
                } else if (choice < 90) {
                    WriteBatch batch = workload.batch();
                    db.write(batch);
                    Workload.apply(batch, model);
                } else if (choice < 95) {
                    db.close();
                    db = Sediment.open(storage, options);
                } else {
                    db.sync();
                }
                workload.assertMatches(db, model, "step " + step);
            }
        } finally {
            db.close();
        }
    }
}
