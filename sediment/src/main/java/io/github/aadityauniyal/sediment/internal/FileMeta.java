package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.Bytes;

/** A table file in the database: its number, size, and smallest and largest encoded internal keys. */
public final class FileMeta {

    private final long number;
    private final long size;
    private final byte[] smallest;
    private final byte[] largest;

    public FileMeta(long number, long size, byte[] smallest, byte[] largest) {
        if (smallest.length < 8 || largest.length < 8) {
            throw new IllegalArgumentException("bounds must be encoded internal keys");
        }
        this.number = number;
        this.size = size;
        this.smallest = smallest.clone();
        this.largest = largest.clone();
    }

    public long number() {
        return number;
    }

    public long size() {
        return size;
    }

    public byte[] smallest() {
        return smallest.clone();
    }

    public byte[] largest() {
        return largest.clone();
    }

    /** Whether {@code userKey} falls within this file's key range. */
    public boolean mayContainUserKey(byte[] userKey) {
        return Bytes.compare(userKey, InternalKey.userKeyOf(smallest)) >= 0
                && Bytes.compare(userKey, InternalKey.userKeyOf(largest)) <= 0;
    }

    @Override
    public String toString() {
        return FileNames.table(number) + " (" + size + " bytes)";
    }
}
