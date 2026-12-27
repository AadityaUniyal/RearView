package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class TableBuilderTest {

    @Test
    void encodedOrderMatchesInternalKeyOrder() {
        Random random = new Random(2);
        for (int i = 0; i < 5_000; i++) {
            InternalKey a = randomKey(random);
            InternalKey b = randomKey(random);
            assertEquals(Integer.signum(a.compareTo(b)),
                    Integer.signum(InternalKey.compareEncoded(a.encode(), b.encode())), a + " vs " + b);
        }
        InternalKey highSequence = new InternalKey(new byte[] {1}, InternalKey.MAX_SEQUENCE, ValueType.VALUE);
        InternalKey lowSequence = new InternalKey(new byte[] {1}, 1, ValueType.VALUE);
        assertTrue(InternalKey.compareEncoded(highSequence.encode(), lowSequence.encode()) < 0,
                "the newest version sorts first even when its sequence sets the top bit of the tag");
    }

    @Test
    void writesBlocksIndexFilterAndFooter() throws IOException {
        TreeMap<InternalKey, byte[]> entries = randomEntries(new Random(5), 2_000);
        SimStorage storage = new SimStorage(1);
        TableBuilder.TableSummary summary;
        try (WritableFile file = storage.create("t.sst")) {
            TableBuilder builder = new TableBuilder(file, 512, 16, 10);
            for (Map.Entry<InternalKey, byte[]> e : entries.entrySet()) {
                builder.add(e.getKey().encode(), e.getValue());
            }
            summary = builder.finish();
        }
        assertEquals(entries.size(), summary.entries());
        assertArrayEquals(entries.firstKey().encode(), summary.smallest());
        assertArrayEquals(entries.lastKey().encode(), summary.largest());

        try (ReadableFile file = storage.open("t.sst")) {
            assertEquals(summary.fileSize(), file.size());
            ByteReader footer = new ByteReader(file.read(file.size() - TableFormat.FOOTER_SIZE,
                    TableFormat.FOOTER_SIZE));
            BlockHandle filterHandle = new BlockHandle(footer.readFixed64(), footer.readFixed64());
            BlockHandle indexHandle = new BlockHandle(footer.readFixed64(), footer.readFixed64());
            assertEquals(TableFormat.MAGIC, footer.readFixed64());

            // Walk the index, read every data block, and collect what comes back.
            List<byte[]> keys = new ArrayList<>();
            List<byte[]> values = new ArrayList<>();
            int blocks = 0;
            KvIterator index = new Block(BlockIO.read(file, indexHandle), InternalKey.ENCODED_ORDER).iterator();
            for (index.seekToFirst(); index.valid(); index.next()) {
                blocks++;
                byte[] data = BlockIO.read(file, BlockHandle.decode(index.value()));
                KvIterator it = new Block(data, InternalKey.ENCODED_ORDER).iterator();
                byte[] last = null;
                for (it.seekToFirst(); it.valid(); it.next()) {
                    keys.add(it.key());
                    values.add(it.value());
                    last = it.key();
                }
                assertArrayEquals(index.key(), last, "index entry is the block's last key");
            }
            assertTrue(blocks > 10, "512-byte blocks should split 2,000 entries, got " + blocks);

            int i = 0;
            for (Map.Entry<InternalKey, byte[]> e : entries.entrySet()) {
                assertArrayEquals(e.getKey().encode(), keys.get(i));
                assertArrayEquals(e.getValue(), values.get(i));
                i++;
            }
            assertEquals(entries.size(), i);

            byte[] filter = BlockIO.read(file, filterHandle);
            for (InternalKey key : entries.keySet()) {
                assertTrue(BloomFilter.mayContain(filter, key.userKey()));
            }
        }
    }

    @Test
    void rejectsKeysOutOfOrderAndAFinishedTable() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("t.sst")) {
            TableBuilder builder = new TableBuilder(file, 4096, 16, 10);
            byte[] newer = new InternalKey(new byte[] {1}, 5, ValueType.VALUE).encode();
            byte[] older = new InternalKey(new byte[] {1}, 4, ValueType.VALUE).encode();
            builder.add(newer, new byte[0]);
            assertThrows(IllegalArgumentException.class, () -> builder.add(newer, new byte[0]));
            builder.add(older, new byte[0]);
            assertThrows(IllegalArgumentException.class, () -> builder.add(newer, new byte[0]));
            builder.finish();
            assertThrows(IllegalStateException.class, builder::finish);
        }
    }

    @Test
    void anEmptyTableIsStillWellFormed() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("t.sst")) {
            TableBuilder.TableSummary summary = new TableBuilder(file, 4096, 16, 10).finish();
            assertEquals(0, summary.entries());
            assertEquals(null, summary.smallest());
            assertFalse(summary.fileSize() < TableFormat.FOOTER_SIZE);
        }
    }

    /** Several versions per user key, both types, sequences unique: the shape a memtable flush produces. */
    static TreeMap<InternalKey, byte[]> randomEntries(Random random, int count) {
        TreeMap<InternalKey, byte[]> entries = new TreeMap<>();
        long sequence = 1;
        while (entries.size() < count) {
            byte[] userKey = BlockTest.randomKey(random);
            ValueType type = random.nextInt(5) == 0 ? ValueType.DELETION : ValueType.VALUE;
            byte[] value = new byte[type == ValueType.VALUE ? random.nextInt(30) : 0];
            random.nextBytes(value);
            entries.put(new InternalKey(userKey, sequence++, type), value);
        }
        return entries;
    }

    private static InternalKey randomKey(Random random) {
        byte[] userKey = new byte[random.nextInt(3)];
        random.nextBytes(userKey);
        long sequence = random.nextBoolean() ? random.nextInt(4) : random.nextLong() & InternalKey.MAX_SEQUENCE;
        return new InternalKey(userKey, sequence, random.nextBoolean() ? ValueType.VALUE : ValueType.DELETION);
    }
}
