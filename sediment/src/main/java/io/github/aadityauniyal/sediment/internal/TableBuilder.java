package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Writes an SSTable ({@link TableFormat}) from entries added in internal-key order. The caller syncs and closes
 * the file after {@link #finish()}.
 */
public final class TableBuilder {

    private final WritableFile file;
    private final int blockSize;
    private final int bitsPerKey;
    private final BlockBuilder dataBlock;
    private final BlockBuilder indexBlock = new BlockBuilder(1, InternalKey.ENCODED_ORDER);
    private final List<byte[]> userKeys = new ArrayList<>();

    private byte[] smallest;
    private byte[] largest;
    private long entries;
    private boolean finished;

    public TableBuilder(WritableFile file, int blockSize, int restartInterval, int bitsPerKey) {
        this.file = file;
        this.blockSize = blockSize;
        this.bitsPerKey = bitsPerKey;
        this.dataBlock = new BlockBuilder(restartInterval, InternalKey.ENCODED_ORDER);
    }

    /** Adds an entry. Keys are encoded internal keys and must arrive in strictly increasing internal order. */
    public void add(byte[] internalKey, byte[] value) throws IOException {
        if (finished) {
            throw new IllegalStateException("table already finished");
        }
        if (largest != null && InternalKey.compareEncoded(internalKey, largest) <= 0) {
            throw new IllegalArgumentException("keys must be added in strictly increasing internal order");
        }
        if (smallest == null) {
            smallest = internalKey;
        }
        if (largest == null || !InternalKey.hasUserKey(largest, InternalKey.userKeyOf(internalKey))) {
            userKeys.add(InternalKey.userKeyOf(internalKey));
        }
        largest = internalKey;
        dataBlock.add(internalKey, value);
        entries++;
        if (dataBlock.estimatedSize() >= blockSize) {
            flushDataBlock();
        }
    }

    /** Writes the remaining data, the filter, the index and the footer. */
    public TableSummary finish() throws IOException {
        if (finished) {
            throw new IllegalStateException("table already finished");
        }
        finished = true;
        if (!dataBlock.isEmpty()) {
            flushDataBlock();
        }
        BlockHandle filter = BlockIO.write(file, BloomFilter.build(userKeys, bitsPerKey));
        BlockHandle index = BlockIO.write(file, indexBlock.finish());
        file.append(new ByteWriter(TableFormat.FOOTER_SIZE)
                .writeFixed64(filter.offset())
                .writeFixed64(filter.size())
                .writeFixed64(index.offset())
                .writeFixed64(index.size())
                .writeFixed64(TableFormat.MAGIC)
                .toByteArray());
        return new TableSummary(file.size(), entries, smallest, largest);
    }

    private void flushDataBlock() throws IOException {
        byte[] lastKey = dataBlock.lastKey();
        BlockHandle handle = BlockIO.write(file, dataBlock.finish());
        indexBlock.add(lastKey, handle.encode());
        dataBlock.reset();
    }

    /** What was written: size, entry count and the smallest and largest internal keys. */
    public static final class TableSummary {
        private final long fileSize;
        private final long entries;
        private final byte[] smallest;
        private final byte[] largest;

        TableSummary(long fileSize, long entries, byte[] smallest, byte[] largest) {
            this.fileSize = fileSize;
            this.entries = entries;
            this.smallest = smallest;
            this.largest = largest;
        }

        public long fileSize() {
            return fileSize;
        }

        public long entries() {
            return entries;
        }

        /** Smallest encoded internal key, or {@code null} for an empty table. */
        public byte[] smallest() {
            return smallest == null ? null : Arrays.copyOf(smallest, smallest.length);
        }

        /** Largest encoded internal key, or {@code null} for an empty table. */
        public byte[] largest() {
            return largest == null ? null : Arrays.copyOf(largest, largest.length);
        }
    }
}
