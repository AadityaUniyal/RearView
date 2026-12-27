package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * A long stream of overwrites and deletes over a fixed set of keys, on a real disk, with flushes and compactions on
 * the background thread. Runs only when {@code sediment.soak.minutes} is set, as the nightly CI job does:
 *
 * <pre>mvn -pl sediment test -Dtest=SoakTest -Dsediment.soak.minutes=20</pre>
 *
 * Checks, as it goes: sampled keys read back as the model says, across reopens; and the table files stay within a
 * fixed multiple of the live data and stop growing once the engine has warmed up. A store that leaked space, or
 * whose compaction fell behind for good, would fail the second check.
 */
@EnabledIfSystemProperty(named = "sediment.soak.minutes", matches = "[0-9]+")
class SoakTest {

    private static final int KEYS = 200_000;
    private static final int VALUE_BYTES = 100;
    /** Table bytes allowed per byte of live keys and values. */
    private static final double MAX_SPACE_RATIO = 2.5;

    @TempDir
    Path dir;

    private static byte[] key(int index) {
        return String.format("key%08d", index).getBytes(StandardCharsets.UTF_8);
    }

    /** The value written for {@code index} at {@code version}: derived, so the model stores only versions. */
    private static byte[] value(int index, int version) {
        byte[] value = new byte[VALUE_BYTES];
        new Random(((long) index << 32) | version).nextBytes(value);
        return value;
    }

    @Test
    void sizeStaysSteadyUnderALongWriteStream() throws IOException {
        long minutes = Long.getLong("sediment.soak.minutes");
        long start = System.nanoTime();
        long deadline = start + Duration.ofMinutes(minutes).toNanos();
        long warmedUp = start + (deadline - start) / 4;
        long reopenEvery = Math.max(Duration.ofMinutes(1).toNanos(), (deadline - start) / 6);

        Options options = Options.defaults()
                .withSyncMode(SyncMode.NONE)
                .withMemtableBytes(1L << 20)
                .withTargetFileBytes(1L << 20)
                .withLevelOneBytes(4L << 20);
        Random random = new Random(42);
        // Per key, the version last written, or 0 if absent (never written or deleted).
        int[] versions = new int[KEYS];
        int liveKeys = 0;
        long operations = 0;
        long firstHalfMax = 0;
        long secondHalfMax = 0;
        long nextReopen = start + reopenEvery;

        Sediment db = Sediment.open(dir, options);
        try {
            while (System.nanoTime() < deadline) {
                WriteBatch batch = new WriteBatch();
                for (int i = 0; i < 100; i++) {
                    int index = random.nextInt(KEYS);
                    if (random.nextInt(10) == 0) {
                        batch.delete(key(index));
                        if (versions[index] > 0) {
                            liveKeys--;
                        }
                        versions[index] = -Math.abs(versions[index]) - 1;
                    } else {
                        int version = Math.abs(versions[index]) + 1;
                        batch.put(key(index), value(index, version));
                        if (versions[index] <= 0) {
                            liveKeys++;
                        }
                        versions[index] = version;
                    }
                }
                db.write(batch);
                operations += 100;

                if (operations % 100_000 == 0) {
                    db.sync();
                    for (int i = 0; i < 1000; i++) {
                        int index = random.nextInt(KEYS);
                        byte[] expected = versions[index] > 0 ? value(index, versions[index]) : null;
                        assertArrayEquals(expected, db.get(key(index)), "key " + index + " after " + operations);
                    }
                    EngineStats stats = db.stats();
                    long liveBytes = (long) liveKeys * (key(0).length + VALUE_BYTES);
                    long now = System.nanoTime();
                    System.out.printf("soak: %d ops, %d live keys, %s%n", operations, liveKeys, stats);
                    if (now > warmedUp) {
                        assertTrue(stats.tableBytes() < MAX_SPACE_RATIO * liveBytes, "tables hold "
                                + stats.tableBytes() + " bytes for " + liveBytes + " live bytes: " + stats);
                        if (now < start + (deadline - start) * 5 / 8) {
                            firstHalfMax = Math.max(firstHalfMax, stats.tableBytes());
                        } else {
                            secondHalfMax = Math.max(secondHalfMax, stats.tableBytes());
                        }
                    }
                    if (now > nextReopen) {
                        db.close();
                        db = Sediment.open(dir, options);
                        nextReopen = now + reopenEvery;
                    }
                }
            }
            for (int index = 0; index < KEYS; index++) {
                byte[] expected = versions[index] > 0 ? value(index, versions[index]) : null;
                assertArrayEquals(expected, db.get(key(index)), "key " + index + " at the end");
            }
            System.out.printf("soak: done after %d operations; %s%n", operations, db.stats());
        } finally {
            db.close();
        }
        if (firstHalfMax > 0 && secondHalfMax > 0) {
            assertTrue(secondHalfMax < firstHalfMax * 1.25, "table bytes kept growing: " + firstHalfMax
                    + " then " + secondHalfMax);
        }
    }
}
