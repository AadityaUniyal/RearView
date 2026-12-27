package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import io.github.aadityauniyal.sediment.internal.ValueType;
import java.io.IOException;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Seeded random writes plus a reference model, for tests that compare Sediment with a plain sorted map.
 *
 * <p>The key set is small so keys are written, overwritten and deleted many times, and it includes the cases
 * ordering bugs hide in: the empty key, keys that are prefixes of others, and bytes 0x00, 0x7F, 0x80 and 0xFF.
 */
final class Workload {

    final long seed;
    final Random random;
    final byte[][] keys;

    Workload(long seed) {
        this.seed = seed;
        this.random = new Random(seed);
        this.keys = new byte[][] {
            {}, {'k'}, {'k', '1'}, {'k', '1', '2'}, {'k', '2'},
            {0x00}, {0x00, 0x00}, {0x7F}, {(byte) 0x80}, {(byte) 0xFF}, {(byte) 0xFF, (byte) 0xFF},
            {'a'}, {'b'}, {'c'}, {'d'}, {'e'}, {'f'}, {'g'}, {'h'}, {'i'},
        };
    }

    static TreeMap<byte[], byte[]> newModel() {
        return new TreeMap<>(Bytes.COMPARATOR);
    }

    byte[] key() {
        return keys[random.nextInt(keys.length)];
    }

    byte[] value() {
        byte[] value = new byte[random.nextInt(24)];
        random.nextBytes(value);
        return value;
    }

    /** One to five puts and deletes; occasionally the same key more than once. */
    WriteBatch batch() {
        WriteBatch batch = new WriteBatch();
        int count = 1 + random.nextInt(5);
        for (int i = 0; i < count; i++) {
            if (random.nextInt(4) == 0) {
                batch.delete(key());
            } else {
                batch.put(key(), value());
            }
        }
        return batch;
    }

    static void apply(WriteBatch batch, Map<byte[], byte[]> model) {
        for (WriteBatch.Op op : batch.ops()) {
            if (op.type == ValueType.VALUE) {
                model.put(op.key, op.value);
            } else {
                model.remove(op.key);
            }
        }
    }

    /** Every key in the key set must read back exactly as the model has it. */
    void assertMatches(Sediment db, Map<byte[], byte[]> model, String where) throws IOException {
        for (byte[] key : keys) {
            assertArrayEquals(model.get(key), db.get(key), "seed " + seed + ", " + where + ", key "
                    + Bytes.toHex(key));
        }
    }

    static boolean sameContents(Sediment db, Map<byte[], byte[]> model, byte[][] keys) throws IOException {
        for (byte[] key : keys) {
            if (!java.util.Arrays.equals(model.get(key), db.get(key))) {
                return false;
            }
        }
        return true;
    }
}
