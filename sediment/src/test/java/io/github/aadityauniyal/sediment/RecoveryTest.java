package io.github.aadityauniyal.sediment;

import static io.github.aadityauniyal.sediment.SedimentTest.b;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.LogWriter;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecoveryTest {

    @TempDir
    Path dir;

    @Test
    void reopeningOnDiskRestoresEveryWrite() throws IOException {
        Path path = dir.resolve("db");
        try (Sediment db = Sediment.open(path, Options.defaults())) {
            db.put(b("a"), b("1"));
            db.write(new WriteBatch().put(b("b"), b("2")).put(b("c"), b("3")));
            db.delete(b("c"));
        }
        try (Sediment db = Sediment.open(path, Options.defaults())) {
            assertArrayEquals(b("1"), db.get(b("a")));
            assertArrayEquals(b("2"), db.get(b("b")));
            assertNull(db.get(b("c")));
            assertEquals(3, db.recoveryReport().batchesReplayed());
            assertEquals(1, db.recoveryReport().logsReplayed());

            // Sequences continue after recovery, so a newer write still wins after the next reopen.
            db.put(b("a"), b("newer"));
        }
        try (Sediment db = Sediment.open(path, Options.defaults())) {
            assertArrayEquals(b("newer"), db.get(b("a")));
            assertEquals(2, db.recoveryReport().logsReplayed());
            assertEquals(0, db.recoveryReport().bytesDropped());
        }
    }

    @Test
    void tornTailIsDroppedAndReported() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            db.put(b("kept"), b("yes"));
        }
        appendRawBytes(storage, FileNames.log(1), new byte[] {9, 9, 9, 9, 9});

        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("yes"), db.get(b("kept")));
            RecoveryReport report = db.recoveryReport();
            assertEquals(5, report.bytesDropped());
            assertEquals(1, report.notes().size());
            assertTrue(report.notes().get(0).contains("incomplete header"), report.toString());

            // The torn log is left alone; new writes go to a new log and survive the next reopen.
            db.put(b("after"), b("tear"));
        }
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("tear"), db.get(b("after")));
        }
    }

    @Test
    void replayedLogsAreMadeDurableBeforeNewWrites() throws IOException {
        SimStorage storage = new SimStorage(3);
        // An earlier process wrote a batch but never synced it, and the machine did not crash.
        try (LogWriter log = new LogWriter(storage.create(FileNames.log(1)))) {
            storage.syncDirectory();
            log.add(new WriteBatch().put(b("old"), b("unsynced")).encode(1));
        }

        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("unsynced"), db.get(b("old")));
            db.put(b("new"), b("synced"));
        }
        storage.crash();

        // Without syncing the replayed log, the crash could drop it and keep the newer one: a gap in history.
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertArrayEquals(b("unsynced"), db.get(b("old")));
            assertArrayEquals(b("synced"), db.get(b("new")));
        }
    }

    @Test
    void aGapInSequencesIsCorruption() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create(FileNames.log(1)))) {
            log.add(new WriteBatch().put(b("a"), b("1")).encode(1));
        }
        try (LogWriter log = new LogWriter(storage.create(FileNames.log(2)))) {
            log.add(new WriteBatch().put(b("b"), b("2")).encode(5));
        }
        CorruptionException e = assertThrows(CorruptionException.class,
                () -> Sediment.open(storage, Options.defaults()));
        assertTrue(e.getMessage().contains("does not follow"), e.getMessage());
    }

    @Test
    void aValidRecordThatDoesNotDecodeIsCorruption() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create(FileNames.log(1)))) {
            log.add(new byte[] {1, 2, 3});
        }
        assertThrows(CorruptionException.class, () -> Sediment.open(storage, Options.defaults()));
    }

    private static void appendRawBytes(SimStorage storage, String name, byte[] extra) throws IOException {
        byte[] contents;
        try (ReadableFile file = storage.open(name)) {
            contents = file.read(0, (int) file.size());
        }
        try (WritableFile file = storage.create(name)) {
            file.append(contents);
            file.append(extra);
            file.sync();
        }
        storage.syncDirectory();
    }
}
