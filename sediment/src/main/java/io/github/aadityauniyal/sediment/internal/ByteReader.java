package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.Arrays;

/**
 * Reads what {@link ByteWriter} wrote. Every read is bounds-checked: stored bytes may be damaged, so running out
 * of input or meeting an over-long varint is reported as {@link CorruptionException}, never as an
 * {@link ArrayIndexOutOfBoundsException} or a huge allocation.
 */
public final class ByteReader {

    private final byte[] bytes;
    private final int limit;
    private int position;

    public ByteReader(byte[] bytes) {
        this(bytes, 0, bytes.length);
    }

    public ByteReader(byte[] bytes, int offset, int length) {
        if (offset < 0 || length < 0 || offset + length > bytes.length) {
            throw new IndexOutOfBoundsException("offset " + offset + ", length " + length);
        }
        this.bytes = bytes;
        this.position = offset;
        this.limit = offset + length;
    }

    public int readByte() throws CorruptionException {
        require(1);
        return bytes[position++] & 0xFF;
    }

    public int readFixed32() throws CorruptionException {
        require(4);
        int value = ((bytes[position] & 0xFF) << 24)
                | ((bytes[position + 1] & 0xFF) << 16)
                | ((bytes[position + 2] & 0xFF) << 8)
                | (bytes[position + 3] & 0xFF);
        position += 4;
        return value;
    }

    public long readFixed64() throws CorruptionException {
        long high = readFixed32() & 0xFFFFFFFFL;
        long low = readFixed32() & 0xFFFFFFFFL;
        return (high << 32) | low;
    }

    public int readVarint32() throws CorruptionException {
        long value = readVarint64();
        if (value < 0 || value > Integer.MAX_VALUE) {
            throw new CorruptionException("varint32 out of range: " + value);
        }
        return (int) value;
    }

    public long readVarint64() throws CorruptionException {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int b = readByte();
            if (shift == 63 && b > 1) {
                throw new CorruptionException("varint64 overflows 64 bits");
            }
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new CorruptionException("varint64 longer than 10 bytes");
    }

    public byte[] readBytes(int length) throws CorruptionException {
        if (length < 0) {
            throw new CorruptionException("negative length " + length);
        }
        require(length);
        byte[] out = Arrays.copyOfRange(bytes, position, position + length);
        position += length;
        return out;
    }

    public byte[] readLengthPrefixed() throws CorruptionException {
        return readBytes(readVarint32());
    }

    /** Offset of the next byte to read, in the underlying array. */
    public int position() {
        return position;
    }

    public int remaining() {
        return limit - position;
    }

    public boolean hasRemaining() {
        return position < limit;
    }

    private void require(int count) throws CorruptionException {
        if (count > limit - position) {
            throw new CorruptionException("needed " + count + " bytes, " + (limit - position) + " left");
        }
    }
}
