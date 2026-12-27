package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;

/** Where a block sits in a table file: its offset and the size of its contents, excluding the trailer. */
public final class BlockHandle {

    private final long offset;
    private final long size;

    public BlockHandle(long offset, long size) {
        this.offset = offset;
        this.size = size;
    }

    public long offset() {
        return offset;
    }

    public long size() {
        return size;
    }

    public byte[] encode() {
        return new ByteWriter(20).writeVarint64(offset).writeVarint64(size).toByteArray();
    }

    public static BlockHandle decode(byte[] bytes) throws CorruptionException {
        ByteReader reader = new ByteReader(bytes);
        long offset = reader.readVarint64();
        long size = reader.readVarint64();
        if (offset < 0 || size < 0 || reader.hasRemaining()) {
            throw new CorruptionException("bad block handle");
        }
        return new BlockHandle(offset, size);
    }

    @Override
    public String toString() {
        return "block at " + offset + " (" + size + " bytes)";
    }
}
