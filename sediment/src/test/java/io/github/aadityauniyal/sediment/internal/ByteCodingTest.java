package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ByteCodingTest {

    @Test
    void fixedWidthNumbersAreBigEndian() {
        byte[] bytes = new ByteWriter().writeFixed32(0x01020304).writeFixed64(0x05060708090A0B0CL).toByteArray();
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12}, bytes);
    }

    @Test
    void varintsUseOneByteForSmallNumbers() {
        assertEquals(1, new ByteWriter().writeVarint32(0).size());
        assertEquals(1, new ByteWriter().writeVarint32(127).size());
        assertEquals(2, new ByteWriter().writeVarint32(128).size());
        assertEquals(5, new ByteWriter().writeVarint32(Integer.MAX_VALUE).size());
        assertEquals(10, new ByteWriter().writeVarint64(-1L).size());
    }

    @Test
    void knownVarintEncoding() {
        assertArrayEquals(new byte[] {(byte) 0xAC, 0x02}, new ByteWriter().writeVarint32(300).toByteArray());
    }

    @Test
    void roundTripsRandomValues() throws CorruptionException {
        Random random = new Random(3);
        ByteWriter writer = new ByteWriter(1);
        int[] ints = new int[500];
        long[] longs = new long[500];
        for (int i = 0; i < ints.length; i++) {
            ints[i] = random.nextInt() & Integer.MAX_VALUE >>> random.nextInt(31);
            longs[i] = random.nextLong() >>> random.nextInt(64);
            writer.writeVarint32(ints[i]).writeVarint64(longs[i]).writeFixed32(ints[i]).writeFixed64(longs[i]);
        }
        writer.writeLengthPrefixed(new byte[] {9, 8, 7}).writeByte(255);

        ByteReader reader = new ByteReader(writer.toByteArray());
        for (int i = 0; i < ints.length; i++) {
            assertEquals(ints[i], reader.readVarint32());
            assertEquals(longs[i], reader.readVarint64());
            assertEquals(ints[i], reader.readFixed32());
            assertEquals(longs[i], reader.readFixed64());
        }
        assertArrayEquals(new byte[] {9, 8, 7}, reader.readLengthPrefixed());
        assertEquals(255, reader.readByte());
        assertFalse(reader.hasRemaining());
    }

    @Test
    void negativeVarint32IsRejectedWhenWriting() {
        assertThrows(IllegalArgumentException.class, () -> new ByteWriter().writeVarint32(-1));
    }

    @Test
    void runningOutOfInputIsCorruption() {
        assertThrows(CorruptionException.class, () -> new ByteReader(new byte[3]).readFixed32());
        // A length prefix that promises more bytes than exist must not allocate or read past the end.
        byte[] lies = new ByteWriter().writeVarint32(1_000_000_000).writeByte(1).toByteArray();
        assertThrows(CorruptionException.class, () -> new ByteReader(lies).readLengthPrefixed());
        // A varint whose last byte still has the continuation bit set.
        assertThrows(CorruptionException.class, () -> new ByteReader(new byte[] {(byte) 0x80}).readVarint32());
    }

    @Test
    void overlongVarintsAreCorruption() {
        byte[] eleven = new byte[11];
        java.util.Arrays.fill(eleven, (byte) 0x80);
        assertThrows(CorruptionException.class, () -> new ByteReader(eleven).readVarint64());

        byte[] tooBigFor32 = new ByteWriter().writeVarint64(1L << 40).toByteArray();
        assertThrows(CorruptionException.class, () -> new ByteReader(tooBigFor32).readVarint32());
    }

    @Test
    void readerRespectsItsWindow() throws CorruptionException {
        byte[] bytes = {1, 2, 3, 4, 5};
        ByteReader reader = new ByteReader(bytes, 1, 2);
        assertEquals(2, reader.readByte());
        assertEquals(3, reader.readByte());
        assertThrows(CorruptionException.class, reader::readByte);
    }

    @Test
    void setFixed32PatchesAnEarlierField() {
        ByteWriter writer = new ByteWriter().writeFixed32(0).writeByte(7);
        writer.setFixed32(0, 0x0A0B0C0D);
        assertArrayEquals(new byte[] {10, 11, 12, 13, 7}, writer.toByteArray());
    }
}
