package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.internal.FileMeta;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.Version;
import io.github.aadityauniyal.sediment.storage.DiskStorage;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CompactionTest {

    @TempDir
    Path dir;

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static Options compactOften(boolean background) {
        return Options.defaults()
                .withMemtableBytes(1024)
                .withLevelZeroCompactionTrigger(2)
                .withTargetFileBytes(2048)
                .withBackgroundWork(background);
    }

    /** Random puts and deletes over a few hundred keys, applied to the database and the model. */
    private static void churn(Sediment db, TreeMap<byte[], byte[]> model, Random random, int writes)
            throws IOException {
        for (int i = 0; i < writes; i++) {
            byte[] key = b(String.format("key%03d", random.nextInt(300)));
            if (random.nextInt(5) == 0) {
                db.delete(key);
                model.remove(key);
            } else {
                byte[] value = b("value-" + i);
                db.put(key, value);
                model.put(key, value);
            }
        }
    }

    private static void assertSameAsModel(Sediment db, TreeMap<byte[], byte[]> model) throws IOException {
        for (int i = 0; i < 300; i++) {
            byte[] key = b(String.format("key%03d", i));
            assertArrayEquals(model.get(key), db.get(key), "key" + i);
        }
        List<String> scanned = new ArrayList<>();
        try (Cursor cursor = db.scan(null, null)) {
            while (cursor.next()) {
                scanned.add(new String(cursor.key(), StandardCharsets.UTF_8));
            }
        }
        List<String> expected = new ArrayList<>();
        for (Map.Entry<byte[], byte[]> entry : model.entrySet()) {
            expected.add(new String(entry.getKey(), StandardCharsets.UTF_8));
        }
        assertEquals(expected, scanned);
    }

    private static long tablesOnDisk(Storage storage) throws IOException {
        return storage.list().stream().filter(name -> name.endsWith(".sst")).count();
    }

    private static int tablesListed(Sediment db) {
        int count = 0;
        for (int files : db.filesPerLevel()) {
            count += files;
        }
        return count;
    }

    /** In levels 1 and deeper, files are in key order and no user key appears in two files. */
    static void assertLevelsDoNotOverlap(Version version) {
        for (int level = 1; level < Version.LEVELS; level++) {
            List<FileMeta> files = version.files(level);
            for (int i = 1; i < files.size(); i++) {
                byte[] previousLargest = InternalKey.userKeyOf(files.get(i - 1).largest());
                byte[] smallest = InternalKey.userKeyOf(files.get(i).smallest());
                assertTrue(Bytes.compare(previousLargest, smallest) < 0,
                        "level " + level + ": " + files.get(i - 1) + " and " + files.get(i) + " overlap");
            }
        }
    }

    @Test
    void levelZeroIsCompactedIntoNonOverlappingLevelOneFiles() throws IOException {
        SimStorage storage = new SimStorage(1);
        TreeMap<byte[], byte[]> model = Workload.newModel();
        try (Sediment db = Sediment.open(storage, compactOften(false))) {
            churn(db, model, new Random(1), 4000);
            int[] files = db.filesPerLevel();
            assertTrue(files[0] < 2, "level 0 holds " + files[0] + " files");
            assertTrue(files[1] > 1, "level 1 holds " + files[1] + " files");
            assertLevelsDoNotOverlap(db.currentVersion());
            assertSameAsModel(db, model);
            // Replaced files are gone from the disk once nothing reads them.
            assertEquals(tablesListed(db), tablesOnDisk(storage));
        }
        try (Sediment db = Sediment.open(storage, compactOften(false))) {
            assertSameAsModel(db, model);
        }
    }

    @Test
    void anOpenCursorKeepsTheFilesItReadsUntilItIsClosed() throws IOException {
        SimStorage storage = new SimStorage(2);
        TreeMap<byte[], byte[]> model = Workload.newModel();
        Random random = new Random(2);
        try (Sediment db = Sediment.open(storage, compactOften(false))) {
            churn(db, model, random, 1000);
            TreeMap<byte[], byte[]> before = new TreeMap<>(model);
            Cursor cursor = db.scan(null, null);
            churn(db, model, random, 2000);
            assertTrue(tablesOnDisk(storage) > tablesListed(db), "compaction deleted files the cursor needs");

            List<String> seen = new ArrayList<>();
            while (cursor.next()) {
                seen.add(new String(cursor.key(), StandardCharsets.UTF_8) + "="
                        + new String(cursor.value(), StandardCharsets.UTF_8));
            }
            List<String> expected = new ArrayList<>();
            before.forEach((k, v) -> expected.add(new String(k, StandardCharsets.UTF_8) + "="
                    + new String(v, StandardCharsets.UTF_8)));
            assertEquals(expected, seen);

            cursor.close();
            assertEquals(tablesListed(db), tablesOnDisk(storage));
            assertSameAsModel(db, model);
        }
    }

    @Test
    void dataSettlesIntoDeeperLevelsEachWithinItsTarget() throws IOException {
        SimStorage storage = new SimStorage(4);
        Options options = compactOften(false).withLevelOneBytes(8192).withLevelSizeMultiplier(3);
        TreeMap<byte[], byte[]> model = Workload.newModel();
        Random random = new Random(4);
        try (Sediment db = Sediment.open(storage, options)) {
            for (int i = 0; i < 6000; i++) {
                byte[] key = b(String.format("key%05d", random.nextInt(3000)));
                byte[] value = new byte[20 + random.nextInt(40)];
                random.nextBytes(value);
                db.put(key, value);
                model.put(key, value);
            }
            Version version = db.currentVersion();
            int deepest = 0;
            for (int level = 1; level < Version.LEVELS - 1; level++) {
                if (!version.files(level).isEmpty()) {
                    deepest = level;
                }
                assertTrue(version.bytes(level) < options.maxBytesForLevel(level),
                        "level " + level + " holds " + version.bytes(level) + " bytes");
            }
            assertTrue(deepest >= 2, "nothing reached level 2");
            assertLevelsDoNotOverlap(version);
            assertEquals(tablesListed(db), tablesOnDisk(storage));
            for (Map.Entry<byte[], byte[]> entry : model.entrySet()) {
                assertArrayEquals(entry.getValue(), db.get(entry.getKey()));
            }
        }
        try (Sediment db = Sediment.open(storage, options)) {
            for (Map.Entry<byte[], byte[]> entry : model.entrySet()) {
                assertArrayEquals(entry.getValue(), db.get(entry.getKey()));
            }
        }
    }

    private static long tableBytes(Sediment db) {
        Version version = db.currentVersion();
        long bytes = 0;
        for (int level = 0; level < Version.LEVELS; level++) {
            bytes += version.bytes(level);
        }
        return bytes;
    }

    private static void overwriteAll(Sediment db, int keys, String value) throws IOException {
        for (int i = 0; i < keys; i++) {
            db.put(b(String.format("key%03d", i)), b(value));
        }
    }

    private static Options deep() {
        return compactOften(false).withLevelOneBytes(8192).withLevelSizeMultiplier(4);
    }

    @Test
    void overwrittenVersionsStopTakingSpace() throws IOException {
        try (Sediment db = Sediment.open(new SimStorage(5), deep())) {
            long early = 0;
            for (int round = 0; round < 60; round++) {
                overwriteAll(db, 200, "round-" + round + "-padding-padding");
                if (round == 5) {
                    early = tableBytes(db);
                }
            }
            // Keeping every version would make this about ten times larger.
            assertTrue(tableBytes(db) < 2 * early, tableBytes(db) + " bytes after 60 rounds, " + early + " after 6");
        }
    }

    @Test
    void anOpenSnapshotKeepsTheVersionsItSees() throws IOException {
        try (Sediment db = Sediment.open(new SimStorage(6), deep())) {
            overwriteAll(db, 200, "seen-by-the-snapshot");
            Snapshot snapshot = db.snapshot();
            for (int round = 0; round < 30; round++) {
                overwriteAll(db, 200, "round-" + round + "-padding-padding");
            }
            for (int i = 0; i < 200; i++) {
                assertArrayEquals(b("seen-by-the-snapshot"), db.get(b(String.format("key%03d", i)), snapshot));
            }
            snapshot.close();
        }
    }

    @Test
    void aFilteredValueNeverBringsBackAnOlderOne() throws IOException {
        Options options = deep().withCompactionFilter(
                (key, value) -> new String(value, StandardCharsets.UTF_8).startsWith("expired"));
        Random random = new Random(7);
        try (Sediment db = Sediment.open(new SimStorage(7), options)) {
            overwriteAll(db, 200, "old");
            // Push the old values down into deeper levels.
            for (int i = 0; i < 3000; i++) {
                db.put(b(String.format("filler%05d", random.nextInt(3000))), b("filler-padding-padding"));
            }
            overwriteAll(db, 200, "expired");
            for (int i = 0; i < 3000; i++) {
                db.put(b(String.format("filler%05d", random.nextInt(3000))), b("filler-padding-padding"));
            }
            int filtered = 0;
            for (int i = 0; i < 200; i++) {
                byte[] value = db.get(b(String.format("key%03d", i)));
                if (value == null) {
                    filtered++;
                } else {
                    assertArrayEquals(b("expired"), value, "key" + i + " came back with an older value");
                }
            }
            assertTrue(filtered > 0, "the filter never ran");
        }
    }

    @Test
    void oldFilesAreRewrittenSoTheFilterReachesQuietLevels() throws IOException {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        AtomicBoolean expireOld = new AtomicBoolean(false);
        Options options = deep()
                .withClock(clock)
                .withMaxFileAge(Duration.ofDays(1))
                .withCompactionFilter((key, value) -> expireOld.get() && new String(key, StandardCharsets.UTF_8)
                        .startsWith("old"));
        try (Sediment db = Sediment.open(new SimStorage(8), options)) {
            for (int i = 0; i < 2000; i++) {
                db.put(b(String.format("old%05d", i)), b("recorded-long-ago-padding"));
            }
            for (int i = 0; i < 300; i++) {
                db.put(b(String.format("new%05d", i % 50)), b("recent"));
            }
            long before = tableBytes(db);
            // The old data now counts as expired, but no level is over its target, so nothing rewrites it.
            expireOld.set(true);
            for (int i = 0; i < 300; i++) {
                db.put(b(String.format("new%05d", i % 50)), b("recent"));
            }
            assertArrayEquals(b("recorded-long-ago-padding"), db.get(b("old00000")));

            clock.advance(Duration.ofDays(2));
            for (int i = 0; i < 300; i++) {
                db.put(b(String.format("new%05d", i % 50)), b("recent"));
            }
            for (int i = 0; i < 2000; i++) {
                assertNull(db.get(b(String.format("old%05d", i))), "old" + i);
            }
            assertArrayEquals(b("recent"), db.get(b("new00007")));
            assertTrue(tableBytes(db) < before / 4, tableBytes(db) + " bytes left of " + before);
        }
    }

    @Test
    void compactsOnABackgroundThreadOnRealDisk() throws IOException {
        DiskStorage storage = new DiskStorage(dir);
        TreeMap<byte[], byte[]> model = Workload.newModel();
        try (Sediment db = Sediment.open(storage, compactOften(true))) {
            churn(db, model, new Random(3), 5000);
            assertSameAsModel(db, model);
        }
        try (Sediment db = Sediment.open(storage, compactOften(true))) {
            assertSameAsModel(db, model);
            assertLevelsDoNotOverlap(db.currentVersion());
            assertTrue(db.filesPerLevel()[1] > 0);
        }
    }
}
