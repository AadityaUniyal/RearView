package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.util.zip.CRC32C;
import org.junit.jupiter.api.Test;

class LogWriterTest {

    @Test
    void writesTheDocumentedLayout() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create("1.log"))) {
            log.add(new byte[] {10, 20, 30});
            assertEquals(LogFormat.HEADER_SIZE + 3, log.size());
        }

        ByteReader reader = new ByteReader(readAll(storage, "1.log"));
        int storedCrc = reader.readFixed32();
        assertEquals(3, reader.readFixed32());
        assertEquals(LogFormat.TYPE_FULL, reader.readByte());
        assertArrayEquals(new byte[] {10, 20, 30}, reader.readBytes(3));

        // Recompute the checksum independently: CRC32C of length, type and payload.
        CRC32C crc = new CRC32C();
        crc.update(new byte[] {0, 0, 0, 3, LogFormat.TYPE_FULL, 10, 20, 30});
        assertEquals((int) crc.getValue(), storedCrc);
    }

    @Test
    void recordsFollowEachOtherWithoutPadding() throws IOException, CorruptionException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create("1.log"))) {
            log.add(new byte[0]);
            log.add(new byte[] {1, 2});
        }
        byte[] bytes = readAll(storage, "1.log");
        assertEquals(2 * LogFormat.HEADER_SIZE + 2, bytes.length);

        ByteReader second = new ByteReader(bytes, LogFormat.HEADER_SIZE, bytes.length - LogFormat.HEADER_SIZE);
        second.readFixed32();
        assertEquals(2, second.readFixed32());
    }

    @Test
    void rejectsRecordsOverTheLimit() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create("1.log"))) {
            byte[] tooBig = new byte[LogFormat.MAX_PAYLOAD + 1];
            assertThrows(IllegalArgumentException.class, () -> log.add(tooBig));
            assertEquals(0, log.size());
        }
    }

    @Test
    void syncMakesRecordsDurable() throws IOException {
        SimStorage storage = new SimStorage(1);
        LogWriter log = new LogWriter(storage.create("1.log"));
        storage.syncDirectory();
        log.add(new byte[] {1, 2, 3});
        log.sync();

        storage.crash();

        assertEquals(LogFormat.HEADER_SIZE + 3, readAll(storage, "1.log").length);
    }

    private static byte[] readAll(SimStorage storage, String name) throws IOException {
        try (ReadableFile file = storage.open(name)) {
            return file.read(0, (int) file.size());
        }
    }
}
