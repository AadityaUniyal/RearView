package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class InternalKeyTest {

    private static final byte[] A = {'a'};
    private static final byte[] B = {'b'};

    @Test
    void ordersByKeyThenNewestFirst() {
        List<InternalKey> keys = new ArrayList<>(List.of(
                new InternalKey(B, 1, ValueType.VALUE),
                new InternalKey(A, 1, ValueType.VALUE),
                new InternalKey(A, 9, ValueType.DELETION),
                new InternalKey(A, 5, ValueType.VALUE)));
        Collections.sort(keys);
        assertEquals("61@9:DELETION", keys.get(0).toString());
        assertEquals("61@5:VALUE", keys.get(1).toString());
        assertEquals("61@1:VALUE", keys.get(2).toString());
        assertEquals("62@1:VALUE", keys.get(3).toString());
    }

    @Test
    void seekKeyFindsTheNewestVersionVisibleAtASnapshot() {
        TreeSet<InternalKey> versions = new TreeSet<>(List.of(
                new InternalKey(A, 3, ValueType.VALUE),
                new InternalKey(A, 7, ValueType.DELETION),
                new InternalKey(A, 12, ValueType.VALUE)));

        assertEquals(12, versions.ceiling(InternalKey.seekKey(A, 20)).sequence());
        assertEquals(12, versions.ceiling(InternalKey.seekKey(A, 12)).sequence());
        assertEquals(7, versions.ceiling(InternalKey.seekKey(A, 11)).sequence());
        assertEquals(3, versions.ceiling(InternalKey.seekKey(A, 6)).sequence());
        // Before the first write, the ceiling is past this key's versions.
        assertEquals(null, versions.ceiling(InternalKey.seekKey(A, 2)));
    }

    @Test
    void seekKeySortsBeforeEveryTypeAtItsSequence() {
        InternalKey seek = InternalKey.seekKey(A, 5);
        assertTrue(seek.compareTo(new InternalKey(A, 5, ValueType.DELETION)) <= 0);
        assertTrue(seek.compareTo(new InternalKey(A, 5, ValueType.VALUE)) <= 0);
    }

    @Test
    void encodingRoundTrips() throws CorruptionException {
        Random random = new Random(5);
        for (int i = 0; i < 200; i++) {
            byte[] userKey = new byte[random.nextInt(20)];
            random.nextBytes(userKey);
            long sequence = random.nextLong() & InternalKey.MAX_SEQUENCE;
            ValueType type = random.nextBoolean() ? ValueType.VALUE : ValueType.DELETION;
            InternalKey key = new InternalKey(userKey, sequence, type);

            InternalKey decoded = InternalKey.decode(key.encode());
            assertArrayEquals(userKey, decoded.userKey());
            assertEquals(sequence, decoded.sequence());
            assertEquals(type, decoded.type());
            assertEquals(key, decoded);
            assertEquals(key.hashCode(), decoded.hashCode());
        }
    }

    @Test
    void rejectsOutOfRangeSequencesAndBadEncodings() {
        assertThrows(IllegalArgumentException.class, () -> new InternalKey(A, -1, ValueType.VALUE));
        assertThrows(IllegalArgumentException.class,
                () -> new InternalKey(A, InternalKey.MAX_SEQUENCE + 1, ValueType.VALUE));
        assertThrows(CorruptionException.class, () -> InternalKey.decode(new byte[7]));
        byte[] badType = new InternalKey(A, 1, ValueType.VALUE).encode();
        badType[badType.length - 1] = 9;
        assertThrows(CorruptionException.class, () -> InternalKey.decode(badType));
    }
}
