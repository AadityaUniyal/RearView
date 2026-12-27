package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        return Options.defaults().withMemtableBytes(1024).withBackgroundWork(false);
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

    /** What a flush interrupted between writing its table and recording it would leave behind. */
    private static byte[] leaveUnlistedTable(SimStorage storage) throws IOException {
        try (Sediment db = Sediment.open(storage, small())) {
            for (int i = 0; i < 100; i++) {
                db.put(b(String.format("key%03d", i)), b("v" + i));
            }
        }
        byte[] junk = b("an unfinished table");
        try (WritableFile file = storage.create("000999.sst")) {
            file.append(junk);
            file.sync();
        }
        storage.syncDirectory();
        return junk;
    }

    @Test
    void aTableTheManifestDoesNotListIsReportedAndDeleted() throws IOException {
        SimStorage storage = new SimStorage(3);
        leaveUnlistedTable(storage);
        try (Sediment db = Sediment.open(storage, small())) {
            RecoveryReport report = db.recoveryReport();
            assertEquals(List.of(999L), report.orphanTables());
            assertTrue(report.notes().contains("000999.sst: not listed in the manifest; deleted"), report.toString());
            assertFalse(storage.exists("000999.sst"));
            // Its number is still never handed out again.
            for (int i = 0; i < 200; i++) {
                db.put(b(String.format("more%03d", i)), b("w"));
            }
            assertFalse(storage.exists("000999.sst"));
            for (int i = 0; i < 100; i++) {
                assertArrayEquals(b("v" + i), db.get(b(String.format("key%03d", i))));
            }
        }
    }

    @Test
    void anUnlistedTableIsKeptWhenTheManifestLostItsLastEdit() throws IOException {
        SimStorage storage = new SimStorage(4);
        byte[] junk = leaveUnlistedTable(storage);
        String manifest = storage.list().stream().filter(name -> name.startsWith("MANIFEST-")).findFirst().orElseThrow();
        // A torn final edit: the first bytes of a record that never finished.
        byte[] contents;
        try (ReadableFile file = storage.open(manifest)) {
            contents = file.read(0, (int) file.size());
        }
        try (WritableFile file = storage.create(manifest)) {
            file.append(contents);
            file.append(new byte[] {1, 2, 3, 4, 5, 6, 7});
            file.sync();
        }
        storage.syncDirectory();
        try (Sediment db = Sediment.open(storage, small())) {
            RecoveryReport report = db.recoveryReport();
            assertEquals(List.of(999L), report.orphanTables());
            assertTrue(report.notes().contains("000999.sst: not listed in the manifest; kept, never read"),
                    report.toString());
        }
        try (ReadableFile file = storage.open("000999.sst")) {
            assertArrayEquals(junk, file.read(0, (int) file.size()));
        }
    }
}
