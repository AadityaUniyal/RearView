package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** What a crash can do to the end of a log, tried exhaustively. */
class LogTornTailTest {

    private static final byte[][] RECORDS = {
        {1, 1, 1},
        {2, 2, 2, 2, 2, 2, 2, 2, 2, 2},
        {3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3},
    };

    @Test
    void cuttingTheLastRecordAtEveryByteLeavesTheEarlierRecords() throws IOException {
        byte[] log = LogReaderTest.logOf(RECORDS);
        int lastStart = log.length - LogFormat.HEADER_SIZE - RECORDS[2].length;

        for (int cut = lastStart; cut < log.length; cut++) {
            LogReader reader = LogReaderTest.reader(Arrays.copyOf(log, cut));
            assertArrayEquals(RECORDS[0], reader.next(), "cut at " + cut);
            assertArrayEquals(RECORDS[1], reader.next(), "cut at " + cut);
            assertNull(reader.next(), "cut at " + cut);
            assertEquals(lastStart, reader.validBytes(), "cut at " + cut);
            // Cutting exactly at a record boundary is a clean end, not a torn one.
            if (cut == lastStart) {
                assertNull(reader.stopReason());
            } else {
                assertNotNull(reader.stopReason(), "cut at " + cut);
            }
        }
    }

    @Test
    void flippingAnyBitOfTheLastRecordDropsOnlyThatRecord() throws IOException {
        byte[] log = LogReaderTest.logOf(RECORDS);
        int lastStart = log.length - LogFormat.HEADER_SIZE - RECORDS[2].length;

        for (int at = lastStart; at < log.length; at++) {
            for (int bit = 0; bit < 8; bit++) {
                byte[] damaged = log.clone();
                damaged[at] ^= (byte) (1 << bit);
                LogReader reader = LogReaderTest.reader(damaged);
                String where = "byte " + at + " bit " + bit;
                assertArrayEquals(RECORDS[0], reader.next(), where);
                assertArrayEquals(RECORDS[1], reader.next(), where);
                assertNull(reader.next(), where);
                assertNotNull(reader.stopReason(), where);
            }
        }
    }

    @Test
    void afterARealCrashTheLogIsAPrefixAndKeepsEverythingSynced() throws IOException {
        for (long seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            SimStorage storage = new SimStorage(seed);
            LogWriter log = new LogWriter(storage.create("1.log"));
            storage.syncDirectory();

            List<byte[]> written = new ArrayList<>();
            int synced = 0;
            int count = 1 + random.nextInt(20);
            for (int i = 0; i < count; i++) {
                byte[] payload = new byte[random.nextInt(40)];
                random.nextBytes(payload);
                log.add(payload);
                written.add(payload);
                if (random.nextInt(4) == 0) {
                    log.sync();
                    synced = written.size();
                }
            }

            storage.crash();

            List<byte[]> recovered = new ArrayList<>();
            try (ReadableFile file = storage.open("1.log")) {
                LogReader reader = new LogReader(file);
                for (byte[] record = reader.next(); record != null; record = reader.next()) {
                    recovered.add(record);
                }
            }
            String where = "seed " + seed;
            assertTrue(recovered.size() >= synced, where + ": lost a synced record");
            assertTrue(recovered.size() <= written.size(), where);
            for (int i = 0; i < recovered.size(); i++) {
                assertArrayEquals(written.get(i), recovered.get(i), where + ", record " + i);
            }
        }
    }
}
