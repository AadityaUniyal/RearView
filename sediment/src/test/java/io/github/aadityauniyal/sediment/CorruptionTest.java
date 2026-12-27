package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Flips one bit in one file of a closed database, then reopens and reads everything. Damage may be reported in
 * three ways: open fails with {@link CorruptionException}, a read fails with it, or the recovery report says
 * something was dropped. What must never happen is a read that returns a wrong value while nothing was reported.
 *
 * <p>Keys are written several times, so older tables hold stale values: a damaged filter or index that hid the
 * newest version would show up as a stale value, not as a missing one.
 */
class CorruptionTest {

    private static final int SEEDS = 400;

    @Test
    void aFlippedBitIsReportedAndNeverReturnedAsData() throws IOException {
        int caught = 0;
        int harmless = 0;
        for (long seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            SimStorage storage = new SimStorage(seed);
            Options options = Options.defaults().withMemtableBytes(1024).withBackgroundFlush(false);
            TreeMap<byte[], byte[]> model = Workload.newModel();
            byte[][] keys = new byte[60][];
            try (Sediment db = Sediment.open(storage, options)) {
                for (int i = 0; i < keys.length; i++) {
                    keys[i] = String.format("key%03d", i).getBytes();
                }
                for (int round = 0; round < 4; round++) {
                    for (byte[] key : keys) {
                        byte[] value = new byte[1 + random.nextInt(30)];
                        random.nextBytes(value);
                        db.put(key, value);
                        model.put(key, value);
                    }
                }
            }

            List<String> files = storage.list().stream().filter(name -> !name.equals("LOCK")).toList();
            String victim = files.get(random.nextInt(files.size()));
            long size;
            try (ReadableFile file = storage.open(victim)) {
                size = file.size();
            }
            if (size == 0) {
                continue;
            }
            long position = (long) (random.nextDouble() * size);
            storage.flipBit(victim, position, random.nextInt(8));
            String where = "seed " + seed + ": bit flipped in " + victim + " at byte " + position + " of " + size;

            Outcome outcome = readEverything(storage, options, keys, model, where);
            if (outcome == Outcome.REPORTED) {
                caught++;
            } else {
                harmless++;
            }
        }
        // Guards the test itself: most flips must land somewhere that matters and be caught.
        assertTrue(caught > SEEDS / 2, "only " + caught + " of " + SEEDS + " flips were caught");
        assertTrue(caught + harmless > SEEDS * 9 / 10);
    }

    private enum Outcome { REPORTED, ALL_CORRECT }

    private static Outcome readEverything(SimStorage storage, Options options, byte[][] keys,
            TreeMap<byte[], byte[]> model, String where) throws IOException {
        Sediment db;
        try {
            db = Sediment.open(storage, options);
        } catch (CorruptionException e) {
            return Outcome.REPORTED;
        }
        try {
            RecoveryReport report = db.recoveryReport();
            boolean reported = report.bytesDropped() > 0 || !report.notes().isEmpty();
            for (byte[] key : keys) {
                byte[] actual;
                try {
                    actual = db.get(key);
                } catch (CorruptionException e) {
                    reported = true;
                    continue;
                }
                if (!Arrays.equals(model.get(key), actual) && !reported) {
                    fail(where + ": " + new String(key) + " read back wrong, and nothing was reported");
                }
            }
            try (Cursor cursor = db.scan(null, null)) {
                int i = 0;
                while (cursor.next()) {
                    if (i >= keys.length || !Arrays.equals(keys[i], cursor.key())
                            || !Arrays.equals(model.get(keys[i]), cursor.value())) {
                        if (!reported) {
                            fail(where + ": scan returned a wrong entry at position " + i + ", and nothing was reported");
                        }
                    }
                    i++;
                }
                if (i != keys.length && !reported) {
                    fail(where + ": scan returned " + i + " entries instead of " + keys.length);
                }
            } catch (CorruptionException e) {
                reported = true;
            }
            return reported ? Outcome.REPORTED : Outcome.ALL_CORRECT;
        } finally {
            db.close();
        }
    }
}
