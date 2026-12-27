package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SedimentTest {

    @TempDir
    Path dir;

    @Test
    void putGetDeleteOnDisk() throws IOException {
        try (Sediment db = Sediment.open(dir.resolve("db"), Options.defaults())) {
            assertNull(db.get(b("k")));
            db.put(b("k"), b("v1"));
            assertArrayEquals(b("v1"), db.get(b("k")));
            db.put(b("k"), b("v2"));
            assertArrayEquals(b("v2"), db.get(b("k")));
            db.delete(b("k"));
            assertNull(db.get(b("k")));
        }
    }

    @Test
    void batchAppliesEveryOperationInOrder() throws IOException {
        try (Sediment db = Sediment.open(new SimStorage(1), Options.defaults())) {
            db.put(b("gone"), b("x"));
            db.write(new WriteBatch()
                    .put(b("a"), b("1"))
                    .put(b("a"), b("2"))
                    .delete(b("gone"))
                    .put(b("b"), b("3")));

            assertArrayEquals(b("2"), db.get(b("a")));
            assertArrayEquals(b("3"), db.get(b("b")));
            assertNull(db.get(b("gone")));
            db.write(new WriteBatch());
        }
    }

    @Test
    void returnedValuesAreCopies() throws IOException {
        try (Sediment db = Sediment.open(new SimStorage(1), Options.defaults())) {
            db.put(b("k"), b("v"));
            db.get(b("k"))[0] = 'X';
            assertArrayEquals(b("v"), db.get(b("k")));
        }
    }

    @Test
    void everyWriteIsSynced() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            long before = storage.syncCalls();
            db.put(b("a"), b("1"));
            db.delete(b("a"));
            assertTrue(storage.syncCalls() >= before + 2);
        }
    }

    @Test
    void refusesWritesAfterAFailedWrite() throws IOException {
        SimStorage storage = new SimStorage(1);
        Sediment db = Sediment.open(storage, Options.defaults());
        db.put(b("a"), b("1"));

        storage.crash();

        assertThrows(IOException.class, () -> db.put(b("b"), b("2")));
        IOException later = assertThrows(IOException.class, () -> db.put(b("c"), b("3")));
        assertTrue(later.getMessage().contains("reopen"), later.getMessage());
        // The failed write must not have become visible.
        assertNull(db.get(b("b")));
    }

    @Test
    void closedDatabaseRejectsCalls() throws IOException {
        Sediment db = Sediment.open(new SimStorage(1), Options.defaults());
        db.close();
        db.close();
        assertThrows(IllegalStateException.class, () -> db.get(b("k")));
        assertThrows(IllegalStateException.class, () -> db.put(b("k"), b("v")));
    }

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
