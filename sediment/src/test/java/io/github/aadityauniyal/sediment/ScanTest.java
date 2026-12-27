package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScanTest {

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> all(Cursor cursor) throws IOException {
        List<String> out = new ArrayList<>();
        try (cursor) {
            while (cursor.next()) {
                out.add(new String(cursor.key(), StandardCharsets.UTF_8) + "="
                        + new String(cursor.value(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    private static Sediment open(SimStorage storage) throws IOException {
        return Sediment.open(storage, Options.defaults().withMemtableBytes(512).withBackgroundFlush(false));
    }

    @Test
    void scansARangeInOrderWithoutDeletedKeys() throws IOException {
        try (Sediment db = open(new SimStorage(1))) {
            db.put(b("c"), b("3"));
            db.put(b("a"), b("1"));
            db.put(b("d"), b("4"));
            db.put(b("b"), b("2"));
            db.put(b("b"), b("2b"));
            db.delete(b("c"));
            assertEquals(List.of("a=1", "b=2b", "d=4"), all(db.scan(null, null)));
            assertEquals(List.of("b=2b"), all(db.scan(b("b"), b("d"))));
            assertEquals(List.of("b=2b", "d=4"), all(db.scan(b("ab"), null)));
            assertEquals(List.of(), all(db.scan(b("d"), b("a"))));
        }
    }

    @Test
    void scansAcrossTheMemtableAndSeveralTables() throws IOException {
        SimStorage storage = new SimStorage(2);
        List<String> expected = new ArrayList<>();
        try (Sediment db = open(storage)) {
            for (int round = 0; round < 3; round++) {
                for (int i = 0; i < 60; i++) {
                    db.put(b(String.format("k%03d", i)), b("r" + round));
                }
            }
            for (int i = 0; i < 60; i += 3) {
                db.delete(b(String.format("k%03d", i)));
            }
            for (int i = 0; i < 60; i++) {
                if (i % 3 != 0) {
                    expected.add(String.format("k%03d", i) + "=r2");
                }
            }
            assertEquals(expected, all(db.scan(null, null)));
        }
        try (Sediment db = open(storage)) {
            assertEquals(expected, all(db.scan(null, null)));
        }
    }

    @Test
    void aSnapshotKeepsSeeingTheOldState() throws IOException {
        try (Sediment db = open(new SimStorage(3))) {
            db.put(b("a"), b("old"));
            db.put(b("b"), b("old"));
            try (Snapshot snapshot = db.snapshot()) {
                db.put(b("a"), b("new"));
                db.delete(b("b"));
                db.put(b("c"), b("new"));
                // Enough writes to flush the snapshot's data out of the memtable.
                for (int i = 0; i < 100; i++) {
                    db.put(b(String.format("z%03d", i)), b("filler"));
                }
                assertArrayEquals(b("old"), db.get(b("a"), snapshot));
                assertArrayEquals(b("old"), db.get(b("b"), snapshot));
                assertNull(db.get(b("c"), snapshot));
                assertEquals(List.of("a=old", "b=old"), all(db.scan(null, b("z"), snapshot)));
                assertEquals(List.of("a=new", "c=new"), all(db.scan(null, b("z"))));
            }
        }
    }

    @Test
    void aCursorDoesNotSeeLaterWrites() throws IOException {
        try (Sediment db = open(new SimStorage(4))) {
            db.put(b("a"), b("1"));
            Cursor cursor = db.scan(null, null);
            db.put(b("b"), b("2"));
            assertEquals(List.of("a=1"), all(cursor));
        }
    }

    @Test
    void misuseIsRejected() throws IOException {
        try (Sediment db = open(new SimStorage(5)); Sediment other = open(new SimStorage(6))) {
            Snapshot snapshot = db.snapshot();
            assertThrows(IllegalArgumentException.class, () -> other.get(b("a"), snapshot));
            snapshot.close();
            assertThrows(IllegalStateException.class, () -> db.get(b("a"), snapshot));
            Cursor cursor = db.scan(null, null);
            assertFalse(cursor.next());
            assertThrows(IllegalStateException.class, cursor::key);
        }
    }
}
