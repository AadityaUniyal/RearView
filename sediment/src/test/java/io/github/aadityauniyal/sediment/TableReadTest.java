package io.github.aadityauniyal.sediment;

import static io.github.aadityauniyal.sediment.SedimentTest.b;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.sediment.internal.FileMeta;
import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.TableBuilder;
import io.github.aadityauniyal.sediment.internal.ValueType;
import io.github.aadityauniyal.sediment.internal.VersionEdit;
import io.github.aadityauniyal.sediment.internal.VersionSet;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Reads that reach table files, with tables placed by hand so each rule can be checked on its own. */
class TableReadTest {

    @Test
    void readsResolveAcrossMemtableLevelZeroAndDeeperLevels() throws IOException {
        SimStorage storage = new SimStorage(1);
        VersionSet versions = VersionSet.empty(storage);
        versions.writeSnapshot();
        addTable(storage, versions, 1, entries(
                put("a", 1, "a-old"), put("b", 2, "b-old"), put("c", 3, "c-deep")));
        addTable(storage, versions, 0, entries(del("b", 4), put("d", 5, "d-older")));
        addTable(storage, versions, 0, entries(put("a", 6, "a-new"), put("d", 7, "d-newer")));
        versions.logAndApply(new VersionEdit().setLastSequence(7));
        versions.close();

        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("a-new"), db.get(b("a")), "newest level-0 table wins over level 1");
            assertNull(db.get(b("b")), "a level-0 tombstone hides an older value in level 1");
            assertArrayEquals(b("c-deep"), db.get(b("c")), "found only in level 1");
            assertArrayEquals(b("d-newer"), db.get(b("d")), "of two overlapping level-0 tables, the newer wins");
            assertNull(db.get(b("e")));

            db.put(b("c"), b("memtable"));
            db.delete(b("a"));
            assertArrayEquals(b("memtable"), db.get(b("c")), "the memtable wins over every table");
            assertNull(db.get(b("a")), "a memtable tombstone hides table values");
        }
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("memtable"), db.get(b("c")));
            assertNull(db.get(b("a")));
            assertArrayEquals(b("d-newer"), db.get(b("d")));
            assertEquals(1, storage.list().stream().filter(n -> FileNames.parseManifest(n).isPresent()).count(),
                    "each open writes a fresh manifest and removes the old one");
        }
    }

    @Test
    void aTableTheManifestListsMustExist() throws IOException {
        SimStorage storage = new SimStorage(1);
        VersionSet versions = VersionSet.empty(storage);
        versions.writeSnapshot();
        FileMeta file = addTable(storage, versions, 0, entries(put("a", 1, "x")));
        versions.close();
        storage.delete(FileNames.table(file.number()));

        CorruptionException e = assertThrows(CorruptionException.class,
                () -> Sediment.open(storage, Options.defaults()));
        assertEquals(true, e.getMessage().contains("missing"), e.getMessage());
    }

    @Test
    void sequencesContinueAfterTheTablesLastSequence() throws IOException {
        SimStorage storage = new SimStorage(1);
        VersionSet versions = VersionSet.empty(storage);
        versions.writeSnapshot();
        addTable(storage, versions, 0, entries(put("k", 10, "from-table")));
        versions.logAndApply(new VersionEdit().setLastSequence(10));
        versions.close();

        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            db.put(b("k"), b("newer"));
        }
        // If the new write had reused a sequence at or below 10, the table's version would win here.
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("newer"), db.get(b("k")));
        }
    }

    static FileMeta addTable(Storage storage, VersionSet versions, int level, TreeMap<InternalKey, byte[]> entries)
            throws IOException {
        long number = versions.newFileNumber();
        TableBuilder.TableSummary summary;
        try (WritableFile file = storage.create(FileNames.table(number))) {
            TableBuilder builder = new TableBuilder(file, 4096, 16, 10);
            for (Map.Entry<InternalKey, byte[]> e : entries.entrySet()) {
                builder.add(e.getKey().encode(), e.getValue());
            }
            summary = builder.finish();
            file.sync();
        }
        storage.syncDirectory();
        FileMeta meta = new FileMeta(number, summary.fileSize(), summary.smallest(), summary.largest());
        versions.logAndApply(new VersionEdit().addFile(level, meta));
        return meta;
    }

    @SafeVarargs
    static TreeMap<InternalKey, byte[]> entries(Map.Entry<InternalKey, byte[]>... entries) {
        TreeMap<InternalKey, byte[]> map = new TreeMap<>();
        for (Map.Entry<InternalKey, byte[]> e : entries) {
            map.put(e.getKey(), e.getValue());
        }
        return map;
    }

    static Map.Entry<InternalKey, byte[]> put(String key, long sequence, String value) {
        return Map.entry(new InternalKey(b(key), sequence, ValueType.VALUE), b(value));
    }

    static Map.Entry<InternalKey, byte[]> del(String key, long sequence) {
        return Map.entry(new InternalKey(b(key), sequence, ValueType.DELETION), new byte[0]);
    }
}
