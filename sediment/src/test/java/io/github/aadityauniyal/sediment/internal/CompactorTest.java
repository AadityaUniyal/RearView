package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The rules for what compaction drops, on hand-built tables. */
class CompactorTest {

    private SimStorage storage;
    private VersionSet versions;
    private TableCache tables;
    private Compactor compactor;

    @BeforeEach
    void setUp() throws IOException {
        storage = new SimStorage(1);
        versions = VersionSet.empty(storage);
        versions.writeSnapshot();
        tables = new TableCache(storage, new BlockCache(0));
        compactor = new Compactor(storage, versions, tables, Options.defaults());
    }

    private static InternalKey key(String userKey, long sequence, ValueType type) {
        return new InternalKey(userKey.getBytes(StandardCharsets.UTF_8), sequence, type);
    }

    private static InternalKey put(String userKey, long sequence) {
        return key(userKey, sequence, ValueType.VALUE);
    }

    private static InternalKey del(String userKey, long sequence) {
        return key(userKey, sequence, ValueType.DELETION);
    }

    /** Writes a table holding {@code keys} and lists it in {@code level}. */
    private FileMeta table(int level, InternalKey... keys) throws IOException {
        TreeMap<InternalKey, byte[]> entries = new TreeMap<>();
        for (InternalKey key : keys) {
            byte[] value = key.type() == ValueType.DELETION ? new byte[0]
                    : ("v" + key.sequence()).getBytes(StandardCharsets.UTF_8);
            entries.put(key, value);
        }
        long number = versions.newFileNumber();
        TableBuilder.TableSummary summary;
        try (WritableFile file = storage.create(FileNames.table(number))) {
            TableBuilder builder = new TableBuilder(file, 4096, 16, 10);
            for (Map.Entry<InternalKey, byte[]> entry : entries.entrySet()) {
                builder.add(entry.getKey().encode(), entry.getValue());
            }
            summary = builder.finish();
            file.sync();
        }
        FileMeta meta = new FileMeta(number, summary.fileSize(), summary.smallest(), summary.largest());
        versions.logAndApply(new VersionEdit().addFile(level, meta));
        return meta;
    }

    /** Compacts the given level-0 files into level 1 and lists what level 1 then holds. */
    private List<String> compactLevelZero(long oldestSequenceInUse, FileMeta... inputs) throws IOException {
        return compactLevelZero(oldestSequenceInUse, -1, inputs);
    }

    private List<String> compactLevelZero(long oldestSequenceInUse, long newestSnapshot, FileMeta... inputs)
            throws IOException {
        Compaction compaction = new Compaction(0, List.of(inputs), List.of());
        compactor.run(compaction, versions.current(), oldestSequenceInUse, newestSnapshot);
        List<String> result = new ArrayList<>();
        for (FileMeta file : versions.current().files(1)) {
            KvIterator it = tables.get(file.number()).iterator();
            for (it.seekToFirst(); it.valid(); it.next()) {
                InternalKey entry = InternalKey.decode(it.key());
                result.add(new String(entry.userKey(), StandardCharsets.UTF_8) + "@" + entry.sequence()
                        + (entry.type() == ValueType.DELETION ? " deleted" : ""));
            }
        }
        return result;
    }

    @Test
    void aVersionGoesOnlyOnceEveryReaderSeesANewerOne() throws IOException {
        FileMeta newer = table(0, put("a", 5), put("b", 6));
        FileMeta older = table(0, put("a", 3), put("a", 1), put("b", 2));
        // A reader at sequence 4 sees a@3 and b@2, so both stay. a@1 is hidden by a@3 for every reader, so it goes.
        assertEquals(List.of("a@5", "a@3", "b@6", "b@2"), compactLevelZero(4, newer, older));
    }

    @Test
    void withNoOlderReaderOnlyTheNewestVersionStays() throws IOException {
        FileMeta newer = table(0, put("a", 5), put("b", 6));
        FileMeta older = table(0, put("a", 3), put("a", 1), put("b", 2));
        assertEquals(List.of("a@5", "b@6"), compactLevelZero(10, newer, older));
    }

    @Test
    void aTombstoneWithNothingBelowItGoesWithEverythingItHides() throws IOException {
        FileMeta newer = table(0, del("b", 7), put("c", 8));
        FileMeta older = table(0, put("b", 2));
        assertEquals(List.of("c@8"), compactLevelZero(10, newer, older));
    }

    @Test
    void aTombstoneStaysWhileADeeperLevelHoldsItsKey() throws IOException {
        table(2, put("b", 1));
        FileMeta newer = table(0, del("b", 7), put("c", 8));
        FileMeta older = table(0, put("b", 2));
        // b@2 goes (hidden by the tombstone for everyone); the tombstone must stay to keep hiding b@1.
        assertEquals(List.of("b@7 deleted", "c@8"), compactLevelZero(10, newer, older));
    }

    @Test
    void aTombstoneNewerThanAnOpenSnapshotStays() throws IOException {
        FileMeta newer = table(0, del("b", 7), put("c", 8));
        FileMeta older = table(0, put("b", 2));
        assertEquals(List.of("b@7 deleted", "b@2", "c@8"), compactLevelZero(6, newer, older));
    }

    /** From here on, compaction drops every value of key {@code b}. */
    private void filterOutB() {
        compactor = new Compactor(storage, versions, tables, Options.defaults()
                .withCompactionFilter((key, value) -> new String(key, StandardCharsets.UTF_8).equals("b")));
    }

    @Test
    void aFilteredValueWithNothingBelowGoesWithItsOlderVersions() throws IOException {
        filterOutB();
        FileMeta newer = table(0, put("b", 7), put("c", 8));
        FileMeta older = table(0, put("b", 2));
        assertEquals(List.of("c@8"), compactLevelZero(10, newer, older));
    }

    @Test
    void aFilteredValueBecomesATombstoneWhileADeeperLevelHoldsItsKey() throws IOException {
        filterOutB();
        table(2, put("b", 1));
        FileMeta newer = table(0, put("b", 7), put("c", 8));
        FileMeta older = table(0, put("b", 2));
        assertEquals(List.of("b@7 deleted", "c@8"), compactLevelZero(10, newer, older));
    }

    @Test
    void theFilterNeverSeesWhatAnOpenSnapshotSees() throws IOException {
        filterOutB();
        FileMeta newer = table(0, put("b", 7), put("c", 8));
        FileMeta older = table(0, put("b", 2));
        // A snapshot at 7 sees b@7, so the filter leaves it; b@2 is hidden from every reader by b@7.
        assertEquals(List.of("b@7", "c@8"), compactLevelZero(7, 7, newer, older));
    }
}
