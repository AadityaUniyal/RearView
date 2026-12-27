package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class TableTest {

    @Test
    void getFindsTheNewestVisibleVersionAtEverySnapshot() throws IOException {
        Random random = new Random(8);
        TreeMap<InternalKey, byte[]> entries = TableBuilderTest.randomEntries(random, 1_500);
        long maxSequence = entries.size();
        try (Table table = Table.open(write(entries, 256))) {
            for (InternalKey key : entries.keySet()) {
                for (long snapshot : new long[] {key.sequence(), key.sequence() - 1, maxSequence,
                        1 + random.nextInt((int) maxSequence)}) {
                    assertLookup(entries, table, key.userKey(), snapshot);
                }
            }
            for (int i = 0; i < 500; i++) {
                assertLookup(entries, table, BlockTest.randomKey(random), maxSequence);
            }
        }
    }

    @Test
    void iteratorReturnsEveryEntryInOrder() throws IOException {
        TreeMap<InternalKey, byte[]> entries = TableBuilderTest.randomEntries(new Random(3), 1_000);
        try (Table table = Table.open(write(entries, 200))) {
            KvIterator it = table.iterator();
            it.seekToFirst();
            for (Map.Entry<InternalKey, byte[]> e : entries.entrySet()) {
                assertTrue(it.valid());
                assertArrayEquals(e.getKey().encode(), it.key());
                assertArrayEquals(e.getValue(), it.value());
                it.next();
            }
            assertFalse(it.valid());
        }
    }

    @Test
    void seekLandsOnTheCeilingAcrossBlockBoundaries() throws IOException {
        Random random = new Random(12);
        TreeMap<InternalKey, byte[]> entries = TableBuilderTest.randomEntries(random, 800);
        try (Table table = Table.open(write(entries, 128))) {
            for (int i = 0; i < 1_000; i++) {
                InternalKey target = InternalKey.seekKey(BlockTest.randomKey(random), random.nextInt(900));
                KvIterator it = table.iterator();
                it.seek(target.encode());
                InternalKey expected = entries.ceilingKey(target);
                if (expected == null) {
                    assertFalse(it.valid());
                } else {
                    assertArrayEquals(expected.encode(), it.key(), "seek " + target);
                }
            }
        }
    }

    @Test
    void emptyTableFindsNothing() throws IOException {
        try (Table table = Table.open(write(new TreeMap<>(), 4096))) {
            assertEquals(Lookup.ABSENT, table.get(new byte[] {1}, 100));
            KvIterator it = table.iterator();
            it.seekToFirst();
            assertFalse(it.valid());
        }
    }

    @Test
    void rejectsFilesThatAreNotTables() throws IOException {
        TreeMap<InternalKey, byte[]> entries = TableBuilderTest.randomEntries(new Random(1), 50);
        byte[] good = readAll(write(entries, 4096));

        assertThrows(CorruptionException.class, () -> Table.open(fileWith(new byte[10])));
        assertThrows(CorruptionException.class, () -> Table.open(fileWith(new byte[100])));

        byte[] badMagic = good.clone();
        badMagic[badMagic.length - 1] ^= 1;
        assertThrows(CorruptionException.class, () -> Table.open(fileWith(badMagic)));

        byte[] truncated = Arrays.copyOfRange(good, 10, good.length);
        assertThrows(CorruptionException.class, () -> Table.open(fileWith(truncated)));
    }

    private static void assertLookup(TreeMap<InternalKey, byte[]> entries, Table table, byte[] userKey,
            long snapshot) throws IOException {
        Lookup actual = table.get(userKey, snapshot);
        InternalKey newest = entries.ceilingKey(InternalKey.seekKey(userKey, snapshot));
        String where = "key " + io.github.aadityauniyal.sediment.Bytes.toHex(userKey) + " at " + snapshot;
        if (newest == null || !Arrays.equals(newest.userKey(), userKey)) {
            assertEquals(Lookup.State.ABSENT, actual.state(), where);
        } else if (newest.type() == ValueType.DELETION) {
            assertEquals(Lookup.State.DELETED, actual.state(), where);
        } else {
            assertEquals(Lookup.State.FOUND, actual.state(), where);
            assertArrayEquals(entries.get(newest), actual.value(), where);
        }
    }

    static ReadableFile write(TreeMap<InternalKey, byte[]> entries, int blockSize) throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("t.sst")) {
            TableBuilder builder = new TableBuilder(file, blockSize, 16, 10);
            for (Map.Entry<InternalKey, byte[]> e : entries.entrySet()) {
                builder.add(e.getKey().encode(), e.getValue());
            }
            builder.finish();
        }
        return storage.open("t.sst");
    }

    static byte[] readAll(ReadableFile file) throws IOException {
        return file.read(0, (int) file.size());
    }

    static ReadableFile fileWith(byte[] bytes) throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("x")) {
            file.append(bytes);
        }
        return storage.open("x");
    }
}
