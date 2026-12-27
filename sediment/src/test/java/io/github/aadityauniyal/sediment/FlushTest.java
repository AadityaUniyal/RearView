package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.DiskStorage;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FlushTest {

    @TempDir
    Path dir;

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static long tableFiles(Storage storage) throws IOException {
        return storage.list().stream().filter(name -> name.endsWith(".sst")).count();
    }

    private static Options small(boolean background) {
        return Options.defaults().withMemtableBytes(2048).withBackgroundFlush(background);
    }

    @Test
    void aFullMemtableIsWrittenToATable() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (Sediment db = Sediment.open(storage, small(false))) {
            for (int i = 0; i < 500; i++) {
                db.put(b(String.format("key%04d", i)), b("value" + i));
            }
            assertTrue(tableFiles(storage) >= 2, "expected several tables, found " + tableFiles(storage));
            for (int i = 0; i < 500; i++) {
                assertArrayEquals(b("value" + i), db.get(b(String.format("key%04d", i))));
            }
        }
    }

    @Test
    void theNewestTableWinsForOverwritesAndDeletes() throws IOException {
        SimStorage storage = new SimStorage(2);
        try (Sediment db = Sediment.open(storage, small(false))) {
            for (int round = 0; round < 5; round++) {
                for (int i = 0; i < 100; i++) {
                    db.put(b(String.format("key%03d", i)), b("round" + round + "-" + i));
                }
            }
            for (int i = 0; i < 100; i += 2) {
                db.delete(b(String.format("key%03d", i)));
            }
            // Push the deletes out of the memtable as well.
            for (int i = 0; i < 200; i++) {
                db.put(b(String.format("other%03d", i)), b("x"));
            }
            assertTrue(tableFiles(storage) >= 3);
            for (int i = 0; i < 100; i++) {
                byte[] value = db.get(b(String.format("key%03d", i)));
                if (i % 2 == 0) {
                    assertNull(value, "key" + i);
                } else {
                    assertArrayEquals(b("round4-" + i), value, "key" + i);
                }
            }
        }
    }

    @Test
    void flushedDataSurvivesAReopenWithoutReplayingItsLogs() throws IOException {
        SimStorage storage = new SimStorage(3);
        try (Sediment db = Sediment.open(storage, small(false))) {
            for (int i = 0; i < 400; i++) {
                db.put(b(String.format("key%04d", i)), b("value" + i));
            }
        }
        try (Sediment db = Sediment.open(storage, small(false))) {
            // Only the log written since the last flush is still needed.
            assertEquals(1, db.recoveryReport().logsReplayed());
            for (int i = 0; i < 400; i++) {
                assertArrayEquals(b("value" + i), db.get(b(String.format("key%04d", i))));
            }
        }
    }

    private static long logFiles(Storage storage) throws IOException {
        return storage.list().stream().filter(name -> name.endsWith(".log")).count();
    }

    @Test
    void logsAreDeletedOnceTheirDataIsInATable() throws IOException {
        SimStorage storage = new SimStorage(4);
        try (Sediment db = Sediment.open(storage, small(false))) {
            for (int i = 0; i < 500; i++) {
                db.put(b(String.format("key%04d", i)), b("value" + i));
            }
            assertTrue(tableFiles(storage) >= 2);
            assertEquals(1, logFiles(storage), storage.list().toString());
        }
    }

    @Test
    void aLogLeftBehindByACrashIsDeletedAtOpen() throws IOException {
        SimStorage storage = new SimStorage(5);
        try (Sediment db = Sediment.open(storage, small(false))) {
            for (int i = 0; i < 500; i++) {
                db.put(b(String.format("key%04d", i)), b("value" + i));
            }
        }
        // As if a crash came between the manifest edit and the delete: a log older than the manifest's log number.
        try (var file = storage.create("000001.log")) {
            file.append(b("not a valid log record"));
            file.sync();
        }
        storage.syncDirectory();
        try (Sediment db = Sediment.open(storage, small(false))) {
            assertEquals(1, db.recoveryReport().logsReplayed());
            assertFalse(storage.exists("000001.log"), "stale log was not deleted");
            assertArrayEquals(b("value499"), db.get(b("key0499")));
        }
    }

    @Test
    void flushesOnABackgroundThreadOnRealDisk() throws IOException {
        DiskStorage storage = new DiskStorage(dir);
        try (Sediment db = Sediment.open(storage, small(true))) {
            for (int i = 0; i < 2000; i++) {
                db.put(b(String.format("key%05d", i)), b("value" + i));
                if (i % 97 == 0) {
                    for (int j = 0; j <= i; j += 13) {
                        assertArrayEquals(b("value" + j), db.get(b(String.format("key%05d", j))));
                    }
                }
            }
            assertTrue(tableFiles(storage) >= 2);
        }
        try (Sediment db = Sediment.open(storage, small(true))) {
            for (int i = 0; i < 2000; i++) {
                assertArrayEquals(b("value" + i), db.get(b(String.format("key%05d", i))));
            }
        }
    }
}
