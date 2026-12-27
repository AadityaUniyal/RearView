package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.internal.Memtable.Lookup.State;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MemtableTest {

    @Test
    void returnsTheNewestValue() {
        Memtable memtable = new Memtable();
        memtable.add(1, ValueType.VALUE, b("k"), b("v1"));
        memtable.add(2, ValueType.VALUE, b("k"), b("v2"));

        Memtable.Lookup lookup = memtable.get(b("k"), 10);
        assertEquals(State.FOUND, lookup.state());
        assertArrayEquals(b("v2"), lookup.value());
    }

    @Test
    void tombstoneHidesOlderValues() {
        Memtable memtable = new Memtable();
        memtable.add(1, ValueType.VALUE, b("k"), b("v1"));
        memtable.add(2, ValueType.DELETION, b("k"), null);

        assertEquals(State.DELETED, memtable.get(b("k"), 10).state());
        assertNull(memtable.get(b("k"), 10).value());
    }

    @Test
    void snapshotsSeeOnlyEarlierWrites() {
        Memtable memtable = new Memtable();
        memtable.add(5, ValueType.VALUE, b("k"), b("old"));
        memtable.add(8, ValueType.DELETION, b("k"), null);
        memtable.add(9, ValueType.VALUE, b("k"), b("new"));

        assertEquals(State.ABSENT, memtable.get(b("k"), 4).state());
        assertArrayEquals(b("old"), memtable.get(b("k"), 7).value());
        assertEquals(State.DELETED, memtable.get(b("k"), 8).state());
        assertArrayEquals(b("new"), memtable.get(b("k"), 9).value());
    }

    @Test
    void doesNotConfuseAKeyWithItsNeighbours() {
        Memtable memtable = new Memtable();
        memtable.add(1, ValueType.VALUE, b("ab"), b("x"));
        memtable.add(2, ValueType.VALUE, b("b"), b("y"));

        // "a" is a prefix of "ab", and the ceiling search for "a" lands on "ab": it must not count as a hit.
        assertEquals(State.ABSENT, memtable.get(b("a"), 10).state());
        assertEquals(State.ABSENT, memtable.get(b("abc"), 10).state());
        assertEquals(State.ABSENT, memtable.get(b("c"), 10).state());
    }

    @Test
    void iteratesInInternalKeyOrder() {
        Memtable memtable = new Memtable();
        memtable.add(1, ValueType.VALUE, b("b"), b("1"));
        memtable.add(2, ValueType.VALUE, b("a"), b("2"));
        memtable.add(3, ValueType.DELETION, b("a"), null);

        List<String> order = new ArrayList<>();
        for (Iterator<Map.Entry<InternalKey, byte[]>> it = memtable.iterator(); it.hasNext(); ) {
            order.add(it.next().getKey().toString());
        }
        assertEquals(List.of("61@3:DELETION", "61@2:VALUE", "62@1:VALUE"), order);
    }

    @Test
    void tracksItsApproximateSize() {
        Memtable memtable = new Memtable();
        assertTrue(memtable.isEmpty());
        assertEquals(0, memtable.approximateBytes());

        memtable.add(1, ValueType.VALUE, new byte[100], new byte[1000]);
        long afterOne = memtable.approximateBytes();
        assertTrue(afterOne >= 1100, "size " + afterOne);

        memtable.add(2, ValueType.DELETION, new byte[100], null);
        assertTrue(memtable.approximateBytes() > afterOne);
        assertFalse(memtable.isEmpty());
        assertEquals(2, memtable.size());
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
