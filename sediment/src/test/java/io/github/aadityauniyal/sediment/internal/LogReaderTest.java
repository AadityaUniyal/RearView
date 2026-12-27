package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LogReaderTest {

    @Test
    void readsBackEveryRecordInOrder() throws IOException {
        Random random = new Random(11);
        List<byte[]> written = new ArrayList<>();
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create("1.log"))) {
            for (int i = 0; i < 300; i++) {
                byte[] payload = new byte[random.nextInt(i % 10 == 0 ? 5000 : 50)];
                random.nextBytes(payload);
                written.add(payload);
                log.add(payload);
            }
        }

        try (ReadableFile file = storage.open("1.log")) {
            LogReader reader = new LogReader(file);
            for (byte[] expected : written) {
                assertArrayEquals(expected, reader.next());
            }
            assertNull(reader.next());
            assertNull(reader.stopReason());
            assertEquals(0, reader.droppedBytes());
            assertEquals(file.size(), reader.validBytes());
        }
    }

    @Test
    void emptyLogHasNoRecords() throws IOException {
        SimStorage storage = new SimStorage(1);
        storage.create("1.log").close();
        try (ReadableFile file = storage.open("1.log")) {
            LogReader reader = new LogReader(file);
            assertNull(reader.next());
            assertNull(reader.stopReason());
        }
    }

    @Test
    void stopsAtAChecksumMismatchAndReportsWhatItDropped() throws IOException {
        byte[] log = logOf(new byte[] {1}, new byte[] {2, 2}, new byte[] {3, 3, 3});
        int secondPayload = LogFormat.HEADER_SIZE + 1 + LogFormat.HEADER_SIZE;
        log[secondPayload] ^= 0x01;

        LogReader reader = reader(log);
        assertArrayEquals(new byte[] {1}, reader.next());
        assertNull(reader.next());
        assertTrue(reader.stopReason().startsWith("checksum mismatch"), reader.stopReason());
        assertEquals(LogFormat.HEADER_SIZE + 1, reader.validBytes());
        assertEquals(log.length - (LogFormat.HEADER_SIZE + 1), reader.droppedBytes());
        // Once stopped, it stays stopped.
        assertNull(reader.next());
    }

    @Test
    void stopsAtAnUnknownRecordType() throws IOException {
        byte[] log = logOf(new byte[] {1});
        log[8] = 7;
        LogReader reader = reader(log);
        assertNull(reader.next());
        assertTrue(reader.stopReason().startsWith("unknown record type 7"), reader.stopReason());
    }

    @Test
    void stopsAtAnImpossibleLengthWithoutTryingToReadIt() throws IOException {
        byte[] log = logOf(new byte[] {1});
        log[4] = (byte) 0x7F;
        LogReader reader = reader(log);
        assertNull(reader.next());
        assertTrue(reader.stopReason().startsWith("impossible length"), reader.stopReason());
    }

    static byte[] logOf(byte[]... payloads) throws IOException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create("1.log"))) {
            for (byte[] payload : payloads) {
                log.add(payload);
            }
        }
        try (ReadableFile file = storage.open("1.log")) {
            return file.read(0, (int) file.size());
        }
    }

    static LogReader reader(byte[] contents) throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("x.log")) {
            file.append(contents);
        }
        return new LogReader(storage.open("x.log"));
    }
}
