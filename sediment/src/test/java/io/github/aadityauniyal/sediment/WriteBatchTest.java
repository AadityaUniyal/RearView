package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.internal.ValueType;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class WriteBatchTest {

    @Test
    void encodingRoundTripsInOrder() throws CorruptionException {
        WriteBatch batch = new WriteBatch()
                .put(new byte[] {1}, new byte[] {10, 11})
                .delete(new byte[] {2})
                .put(new byte[0], new byte[0]);

        WriteBatch.Decoded decoded = WriteBatch.decode(batch.encode(42));

        assertEquals(42, decoded.sequence);
        assertEquals(3, decoded.batch.count());
        WriteBatch.Op first = decoded.batch.ops().get(0);
        assertEquals(ValueType.VALUE, first.type);
        assertArrayEquals(new byte[] {1}, first.key);
        assertArrayEquals(new byte[] {10, 11}, first.value);
        WriteBatch.Op second = decoded.batch.ops().get(1);
        assertEquals(ValueType.DELETION, second.type);
        assertNull(second.value);
        assertEquals(0, decoded.batch.ops().get(2).key.length);
    }

    @Test
    void copiesKeysAndValues() {
        byte[] key = {1};
        byte[] value = {2};
        WriteBatch batch = new WriteBatch().put(key, value);
        key[0] = 9;
        value[0] = 9;
        assertArrayEquals(new byte[] {1}, batch.ops().get(0).key);
        assertArrayEquals(new byte[] {2}, batch.ops().get(0).value);
    }

    @Test
    void emptyBatchEncodesToJustItsHeader() throws CorruptionException {
        WriteBatch batch = new WriteBatch();
        assertTrue(batch.isEmpty());
        assertEquals(12, batch.encode(1).length);
        assertEquals(0, WriteBatch.decode(batch.encode(1)).batch.count());
    }

    @Test
    void clearEmptiesTheBatch() {
        WriteBatch batch = new WriteBatch().put(new byte[] {1}, new byte[] {2});
        batch.clear();
        assertEquals(0, batch.count());
        assertEquals(0, batch.approximateBytes());
    }

    @Test
    void rejectsNulls() {
        assertThrows(NullPointerException.class, () -> new WriteBatch().put(null, new byte[0]));
        assertThrows(NullPointerException.class, () -> new WriteBatch().put(new byte[0], null));
        assertThrows(NullPointerException.class, () -> new WriteBatch().delete(null));
    }

    @Test
    void damagedPayloadsAreCorruption() {
        byte[] good = new WriteBatch().put(new byte[] {1}, new byte[] {2}).encode(7);

        // Cut anywhere: always reported, never an unchecked exception.
        for (int cut = 0; cut < good.length; cut++) {
            byte[] truncated = Arrays.copyOf(good, cut);
            assertThrows(CorruptionException.class, () -> WriteBatch.decode(truncated), "cut at " + cut);
        }

        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(CorruptionException.class, () -> WriteBatch.decode(trailing));

        byte[] hugeCount = good.clone();
        hugeCount[8] = 0x7F;
        assertThrows(CorruptionException.class, () -> WriteBatch.decode(hugeCount));

        byte[] badType = good.clone();
        badType[12] = 5;
        assertThrows(CorruptionException.class, () -> WriteBatch.decode(badType));
    }
}
