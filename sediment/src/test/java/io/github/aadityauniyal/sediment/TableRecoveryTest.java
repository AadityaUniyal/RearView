package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Reopening a database whose state is split between table files listed in the manifest and the logs. */
class TableRecoveryTest {

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static Options small() {
        return Options.defaults().withMemtableBytes(1024).withBackgroundFlush(false);
    }

    private static long logFiles(SimStorage storage) throws IOException {
        return storage.list().stream().filter(name -> name.endsWith(".log")).count();
    }

    @Test
    void aCrashAfterSeveralFlushesLosesNoSyncedWrite() throws IOException {
        SimStorage storage = new SimStorage(1);
        Sediment db = Sediment.open(storage, small());
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 150; i++) {
                db.put(b(String.format("key%03d", i)), b("r" + round + "-" + i));
            }
        }
        for (int i = 0; i < 150; i += 5) {
            db.delete(b(String.format("key%03d", i)));
        }
        storage.crash();

        try (Sediment reopened = Sediment.open(storage, small())) {
            RecoveryReport report = reopened.recoveryReport();
            assertEquals(1, report.logsReplayed(), report.toString());
            assertEquals(List.of(), report.orphanTables());
            for (int i = 0; i < 150; i++) {
                byte[] expected = i % 5 == 0 ? null : b("r2-" + i);
                assertArrayEquals(expected, reopened.get(b(String.format("key%03d", i))), "key" + i);
            }
        }
    }

    @Test
    void logsPileUpAcrossReopensUntilAFlushClearsThem() throws IOException {
        SimStorage storage = new SimStorage(2);
        Options large = Options.defaults();
        for (int open = 0; open < 3; open++) {
            try (Sediment db = Sediment.open(storage, large)) {
                assertEquals(open, db.recoveryReport().logsReplayed());
                db.put(b("open" + open), b("x"));
            }
        }
        try (Sediment db = Sediment.open(storage, small())) {
            assertEquals(3, db.recoveryReport().logsReplayed());
            for (int i = 0; i < 100; i++) {
                db.put(b(String.format("fill%03d", i)), b("y"));
            }
            assertEquals(1, logFiles(storage));
        }
        try (Sediment db = Sediment.open(storage, small())) {
            assertEquals(1, db.recoveryReport().logsReplayed());
            for (int open = 0; open < 3; open++) {
                assertArrayEquals(b("x"), db.get(b("open" + open)));
            }
        }
    }

    @Test
    void aTableTheManifestDoesNotListIsReportedKeptAndNeverRead() throws IOException {
        SimStorage storage = new SimStorage(3);
        try (Sediment db = Sediment.open(storage, small())) {
            for (int i = 0; i < 100; i++) {
                db.put(b(String.format("key%03d", i)), b("v" + i));
            }
        }
        // What a flush interrupted between writing its table and recording it would leave behind.
        byte[] junk = b("an unfinished table");
        try (WritableFile file = storage.create("000999.sst")) {
            file.append(junk);
            file.sync();
        }
        storage.syncDirectory();

        try (Sediment db = Sediment.open(storage, small())) {
            RecoveryReport report = db.recoveryReport();
            assertEquals(List.of(999L), report.orphanTables());
            assertTrue(report.notes().stream().anyMatch(note -> note.startsWith("000999.sst")), report.toString());
            // More flushes must not reuse the number.
            for (int i = 0; i < 200; i++) {
                db.put(b(String.format("more%03d", i)), b("w"));
            }
            for (int i = 0; i < 100; i++) {
                assertArrayEquals(b("v" + i), db.get(b(String.format("key%03d", i))));
            }
        }
        try (ReadableFile file = storage.open("000999.sst")) {
            assertArrayEquals(junk, file.read(0, (int) file.size()));
        }
    }
}
