package io.github.aadityauniyal.sediment.internal;

import java.util.Arrays;

/**
 * A growable buffer for building records.
 *
 * <p>Fixed-width numbers are big-endian. Varints are unsigned LEB128: 7 bits per byte, low bits first, with the
 * top bit set on every byte except the last. Small numbers such as key lengths then take one byte.
 */
public final class ByteWriter {

    private byte[] buffer;
    private int size;

    public ByteWriter() {
        this(64);
    }

    public ByteWriter(int initialCapacity) {
        buffer = new byte[Math.max(initialCapacity, 16)];
    }

    public ByteWriter writeByte(int value) {
        ensure(1);
        buffer[size++] = (byte) value;
        return this;
    }

    public ByteWriter writeFixed32(int value) {
        ensure(4);
        buffer[size++] = (byte) (value >>> 24);
        buffer[size++] = (byte) (value >>> 16);
        buffer[size++] = (byte) (value >>> 8);
        buffer[size++] = (byte) value;
        return this;
    }

    public ByteWriter writeFixed64(long value) {
        writeFixed32((int) (value >>> 32));
        return writeFixed32((int) value);
    }

    /** Writes a non-negative int in 1 to 5 bytes. */
    public ByteWriter writeVarint32(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("varint32 must not be negative: " + value);
        }
        return writeVarint64(value);
    }

    /** Writes a long, treated as unsigned, in 1 to 10 bytes. */
    public ByteWriter writeVarint64(long value) {
        ensure(10);
        long v = value;
        while ((v & ~0x7FL) != 0) {
            buffer[size++] = (byte) ((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        buffer[size++] = (byte) v;
        return this;
    }

    public ByteWriter writeBytes(byte[] bytes) {
        return writeBytes(bytes, 0, bytes.length);
    }

    public ByteWriter writeBytes(byte[] bytes, int offset, int length) {
        ensure(length);
        System.arraycopy(bytes, offset, buffer, size, length);
        size += length;
        return this;
    }

    /** A varint length followed by the bytes. */
    public ByteWriter writeLengthPrefixed(byte[] bytes) {
        writeVarint32(bytes.length);
        return writeBytes(bytes);
    }

    /** Overwrites 4 bytes at an earlier position, for fields only known after the rest is written. */
    public void setFixed32(int position, int value) {
        if (position < 0 || position + 4 > size) {
            throw new IndexOutOfBoundsException("position " + position + " with size " + size);
        }
        buffer[position] = (byte) (value >>> 24);
        buffer[position + 1] = (byte) (value >>> 16);
        buffer[position + 2] = (byte) (value >>> 8);
        buffer[position + 3] = (byte) value;
    }

    public int size() {
        return size;
    }

    /** The internal array; only the first {@link #size()} bytes are valid. Avoids a copy on hot paths. */
    public byte[] array() {
        return buffer;
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(buffer, size);
    }

    public void reset() {
        size = 0;
    }

    private void ensure(int extra) {
        if (size + extra > buffer.length) {
            buffer = Arrays.copyOf(buffer, Math.max(size + extra, buffer.length * 2));
        }
    }
}
