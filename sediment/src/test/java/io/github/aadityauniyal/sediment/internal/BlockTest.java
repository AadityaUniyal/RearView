package io.github.aadityauniyal.sediment.internal;

import static io.github.aadityauniyal.sediment.internal.BlockBuilderTest.b;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Bytes;
import io.github.aadityauniyal.sediment.CorruptionException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class BlockTest {

    @Test
    void iteratesEveryEntryInOrder() throws IOException {
        for (int interval : new int[] {1, 2, 16, 1000}) {
            TreeMap<byte[], byte[]> entries = randomEntries(new Random(interval), 300);
            KvIterator it = build(entries, interval).iterator();
            it.seekToFirst();
            for (var entry : entries.entrySet()) {
                assertTrue(it.valid());
                assertArrayEquals(entry.getKey(), it.key());
                assertArrayEquals(entry.getValue(), it.value());
                it.next();
            }
            assertFalse(it.valid());
        }
    }

    @Test
    void seekFindsTheFirstKeyAtOrAfterTheTarget() throws IOException {
        Random random = new Random(7);
        for (int interval : new int[] {1, 3, 16}) {
            TreeMap<byte[], byte[]> entries = randomEntries(random, 200);
            Block block = build(entries, interval);
            for (int i = 0; i < 500; i++) {
                byte[] target = randomKey(random);
                KvIterator it = block.iterator();
                it.seek(target);
                var expected = entries.ceilingEntry(target);
                if (expected == null) {
                    assertFalse(it.valid(), "past the end for " + Bytes.toHex(target));
                } else {
                    assertTrue(it.valid());
                    assertArrayEquals(expected.getKey(), it.key(), "seek " + Bytes.toHex(target));
                    assertArrayEquals(expected.getValue(), it.value());
                }
            }
        }
    }

    @Test
    void seekToAnExistingKeyLandsOnIt() throws IOException {
        TreeMap<byte[], byte[]> entries = randomEntries(new Random(1), 100);
        Block block = build(entries, 16);
        for (byte[] key : entries.keySet()) {
            KvIterator it = block.iterator();
            it.seek(key);
            assertArrayEquals(key, it.key());
        }
    }

    @Test
    void emptyBlockHasNoEntries() throws IOException {
        Block block = new Block(new BlockBuilder(16, Bytes.COMPARATOR).finish(), Bytes.COMPARATOR);
        KvIterator it = block.iterator();
        it.seekToFirst();
        assertFalse(it.valid());
        it.seek(b("anything"));
        assertFalse(it.valid());
    }

    @Test
    void damagedTrailersAreCorruption() {
        assertThrows(CorruptionException.class, () -> new Block(new byte[3], Bytes.COMPARATOR));
        assertThrows(CorruptionException.class, () -> new Block(new byte[] {0, 0, 0, 0}, Bytes.COMPARATOR));
        assertThrows(CorruptionException.class,
                () -> new Block(new byte[] {0, 0, 0, 0x7F}, Bytes.COMPARATOR));
    }

    @Test
    void damagedEntriesAreReportedNotMisread() throws IOException {
        TreeMap<byte[], byte[]> entries = randomEntries(new Random(4), 50);
        byte[] contents = finished(entries, 4);
        // A "shared" count larger than the previous key can only come from damage.
        byte[] lying = contents.clone();
        lying[0] = 0x05;
        KvIterator it = new Block(lying, Bytes.COMPARATOR).iterator();
        assertThrows(CorruptionException.class, it::seekToFirst);

        // Random damage anywhere must either be caught or leave entries in a readable shape, never crash.
        Random random = new Random(9);
        for (int trial = 0; trial < 300; trial++) {
            byte[] damaged = contents.clone();
            damaged[random.nextInt(damaged.length)] ^= (byte) (1 + random.nextInt(255));
            try {
                KvIterator scan = new Block(damaged, Bytes.COMPARATOR).iterator();
                for (scan.seekToFirst(); scan.valid(); scan.next()) {
                    scan.key();
                }
            } catch (CorruptionException expected) {
                // Detected. Checksums around blocks (next step) catch the damage that gets past this.
            }
        }
    }

    static Block build(TreeMap<byte[], byte[]> entries, int interval) throws CorruptionException {
        return new Block(finished(entries, interval), Bytes.COMPARATOR);
    }

    static byte[] finished(TreeMap<byte[], byte[]> entries, int interval) {
        BlockBuilder builder = new BlockBuilder(interval, Bytes.COMPARATOR);
        entries.forEach(builder::add);
        return builder.finish();
    }

    static TreeMap<byte[], byte[]> randomEntries(Random random, int count) {
        TreeMap<byte[], byte[]> entries = new TreeMap<>(Bytes.COMPARATOR);
        while (entries.size() < count) {
            byte[] value = new byte[random.nextInt(20)];
            random.nextBytes(value);
            entries.put(randomKey(random), value);
        }
        return entries;
    }

    /** Keys with shared prefixes, like real ones, so prefix compression is exercised. */
    static byte[] randomKey(Random random) {
        List<Byte> key = new ArrayList<>();
        for (byte b : "route-".getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            key.add(b);
        }
        int length = random.nextInt(6);
        for (int i = 0; i < length; i++) {
            key.add((byte) (random.nextInt(4) == 0 ? random.nextInt(256) : '0' + random.nextInt(10)));
        }
        byte[] out = new byte[random.nextInt(8) == 0 ? random.nextInt(4) : key.size()];
        for (int i = 0; i < out.length && i < key.size(); i++) {
            out[i] = key.get(i);
        }
        return Arrays.copyOf(out, out.length);
    }
}
