package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StatsTest {

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void countersAddUpAfterFlushesAndCompactions() throws IOException {
        Options options = CompactionTest.compactOften(false).withLevelOneBytes(8192);
        try (Sediment db = Sediment.open(new SimStorage(1), options)) {
            EngineStats empty = db.stats();
            assertEquals(0, empty.userBytesWritten());
            assertEquals(0.0, empty.writeAmplification());
            assertEquals(0.0, empty.spaceAmplification());

            long userBytes = 0;
            for (int round = 0; round < 10; round++) {
                for (int i = 0; i < 300; i++) {
                    byte[] key = b(String.format("key%04d", i));
                    byte[] value = b("round-" + round + "-value-" + i);
                    db.put(key, value);
                    userBytes += key.length + value.length;
                }
            }
            EngineStats stats = db.stats();
            assertEquals(userBytes, stats.userBytesWritten());
            assertTrue(stats.logBytesWritten() > userBytes, "log bytes include framing and sequence numbers");
            assertTrue(stats.flushes() > 0 && stats.compactions() > 0, stats.toString());
            assertTrue(stats.compactionBytesRead() > 0 && stats.compactionBytesWritten() > 0, stats.toString());
            // Everything is written to the log, then flushed, then rewritten by compaction at least once.
            assertTrue(stats.writeAmplification() > 2, stats.toString());
            assertTrue(stats.spaceAmplification() >= 1, stats.toString());

            List<Long> expectedFiles = new ArrayList<>();
            for (int files : db.filesPerLevel()) {
                expectedFiles.add((long) files);
            }
            assertEquals(expectedFiles, stats.filesPerLevel());
            long bytes = 0;
            for (long levelBytes : stats.bytesPerLevel()) {
                bytes += levelBytes;
            }
            assertEquals(bytes, stats.tableBytes());
        }
    }

    @Test
    void theFilterSkipsMostTablesThatLackAKey() throws IOException {
        try (Sediment db = Sediment.open(new SimStorage(2), CompactionTest.compactOften(false))) {
            for (int i = 0; i < 2000; i += 2) {
                db.put(b(String.format("key%05d", i)), b("value"));
            }
            long probesBefore = db.stats().tableProbes();
            // Odd keys fall inside the tables' key ranges but were never written.
            for (int i = 1; i < 2000; i += 2) {
                db.get(b(String.format("key%05d", i)));
            }
            EngineStats stats = db.stats();
            long probes = stats.tableProbes() - probesBefore;
            assertTrue(probes > 500, stats.toString());
            assertTrue(stats.filterSkips() > probes * 9 / 10, stats.toString());
        }
    }
}
