package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class BytesTest {

    @Test
    void comparesBytesAsUnsigned() {
        // Signed comparison would put 0x80 (-128) before 0x7f (127).
        assertTrue(Bytes.compare(new byte[] {(byte) 0x80}, new byte[] {0x7f}) > 0);
        assertTrue(Bytes.compare(new byte[] {(byte) 0xff}, new byte[] {0x00}) > 0);
    }

    @Test
    void shorterPrefixSortsFirst() {
        assertTrue(Bytes.compare(new byte[] {1, 2}, new byte[] {1, 2, 0}) < 0);
        assertTrue(Bytes.compare(new byte[0], new byte[] {0}) < 0);
    }

    @Test
    void equalKeysCompareAsZero() {
        assertEquals(0, Bytes.compare(new byte[] {5, 6, 7}, new byte[] {5, 6, 7}));
        assertEquals(0, Bytes.compare(new byte[0], new byte[0]));
    }

    @Test
    void bigEndianTimestampsSortInNumericOrder() {
        // The property RearView's keys depend on: big-endian u64 timestamps sort like the numbers themselves.
        Random random = new Random(42);
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            times.add(random.nextLong() & Long.MAX_VALUE);
        }
        times.add(0L);
        times.add(Long.MAX_VALUE);

        List<byte[]> keys = new ArrayList<>();
        for (long t : times) {
            keys.add(ByteBuffer.allocate(Long.BYTES).putLong(t).array());
        }
        keys.sort(Bytes.COMPARATOR);
        times.sort(Long::compare);

        for (int i = 0; i < times.size(); i++) {
            assertEquals(times.get(i), ByteBuffer.wrap(keys.get(i)).getLong());
        }
    }

    @Test
    void formatsHex() {
        assertEquals("", Bytes.toHex(new byte[0]));
        assertEquals("007f80ff", Bytes.toHex(new byte[] {0x00, 0x7f, (byte) 0x80, (byte) 0xff}));
    }
}
