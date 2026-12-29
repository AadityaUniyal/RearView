package io.github.aadityauniyal.rearview.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrashRecoveryTest {

    @TempDir
    Path dir;

    @Test
    void aKilledSedimentWriterLosesNothingAndItsLogIsReplayed() throws Exception {
        // A memtable large enough that nothing is flushed: every poll is only in the log when the writer dies.
        CrashRecovery.Trial trial = CrashRecovery.trial(StoreKind.SEDIMENT, dir.resolve("sediment"), 20, 64L << 20);
        assertEquals(20_000, trial.pingsWritten());
        assertEquals(0, trial.lost(), "a process crash loses no write that returned, even unsynced");
        assertTrue(trial.logBytes() > 20_000 * 40, "the log holds every ping: " + trial.logBytes());
        assertTrue(trial.report().contains("20 batches replayed"), trial.report());
        assertTrue(trial.openMillis() > 0);
    }

    @Test
    void aKilledRocksDbWriterLosesNothing() throws Exception {
        CrashRecovery.Trial trial = CrashRecovery.trial(StoreKind.ROCKSDB, dir.resolve("rocksdb"), 20, 0);
        assertEquals(0, trial.lost());
        assertTrue(trial.logBytes() > 0, "RocksDB's write-ahead log is replayed too");
    }

    @Test
    void trialsNeedANewDirectoryAndAStoreItCanKill() throws Exception {
        Files.createDirectories(dir.resolve("used"));
        assertThrows(IllegalArgumentException.class,
                () -> CrashRecovery.trial(StoreKind.SEDIMENT, dir.resolve("used"), 1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CrashRecovery.open(StoreKind.POSTGRES, dir.resolve("pg"), 0));
        assertThrows(IllegalArgumentException.class,
                () -> CrashRecovery.open(StoreKind.ROCKSDB, dir.resolve("rocks-64"), 64L << 20));
    }

    @Test
    void theCommandPrintsOneRowPerSetup() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errors, true, StandardCharsets.UTF_8);
        assertEquals(0, Bench.run(new String[] {"recovery", "--dir", dir.resolve("cli").toString(), "--snapshots",
                "3", "--trials", "1"}, out, err, Map.of()), errors.toString(StandardCharsets.UTF_8));
        String printed = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(printed.contains(Bench.RECOVERY_HEAD), printed);
        assertEquals(List.of("| Store | Memtable | Pings written | Log to replay, most (MB) | Open, median (ms) "
                + "| Open, slowest (ms) | Pings lost |", "|---|---|---:|---:|---:|---:|---:|"),
                Bench.RECOVERY_HEAD.lines().toList());
        List<String> rows = printed.lines().filter(line -> line.startsWith("| sediment | ")
                || line.startsWith("| rocksdb | ")).toList();
        assertEquals(3, rows.size(), printed);
        assertTrue(rows.stream().allMatch(row -> row.endsWith("| 0 |")), "nothing lost: " + rows);
        assertEquals(2, Bench.run(new String[] {"recovery", "--dir", dir.resolve("cli").toString()}, out, err,
                Map.of()), "the directory now holds the first run");
    }
}
