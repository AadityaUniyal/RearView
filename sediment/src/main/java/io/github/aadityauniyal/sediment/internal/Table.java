package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import java.io.Closeable;
import java.io.IOException;

/**
 * An open SSTable. The footer, index and filter are read and checked once, when the table is opened; data blocks
 * are read on demand, through the database's {@link BlockCache}. Safe for concurrent readers.
 */
public final class Table implements Closeable {

    private final ReadableFile file;
    private final long number;
    private final BlockCache cache;
    private final Block index;
    private final byte[] filter;

    private Table(ReadableFile file, long number, BlockCache cache, Block index, byte[] filter) {
        this.file = file;
        this.number = number;
        this.cache = cache;
        this.index = index;
        this.filter = filter;
    }

    /** Opens a table with no block cache, taking ownership of {@code file}: closing the table closes it. */
    public static Table open(ReadableFile file) throws IOException {
        return open(file, 0, new BlockCache(0));
    }

    /**
     * Opens table file {@code number}, keeping the data blocks queries read in {@code cache}. Takes ownership of
     * {@code file}: closing the table closes it.
     */
    public static Table open(ReadableFile file, long number, BlockCache cache) throws IOException {
        try {
            long size = file.size();
            if (size < TableFormat.FOOTER_SIZE) {
                throw new CorruptionException("file of " + size + " bytes is too short to be a table");
            }
            ByteReader footer = new ByteReader(file.read(size - TableFormat.FOOTER_SIZE, TableFormat.FOOTER_SIZE));
            BlockHandle filterHandle = new BlockHandle(footer.readFixed64(), footer.readFixed64());
            BlockHandle indexHandle = new BlockHandle(footer.readFixed64(), footer.readFixed64());
            if (footer.readFixed64() != TableFormat.MAGIC) {
                throw new CorruptionException("not a Sediment table: bad magic number");
            }
            if (filterHandle.offset() < 0 || filterHandle.size() < 0
                    || indexHandle.offset() < 0 || indexHandle.size() < 0) {
                throw new CorruptionException("footer holds negative offsets or sizes");
            }
            byte[] filter = BlockIO.read(file, filterHandle);
            Block index = new Block(BlockIO.read(file, indexHandle), InternalKey.ENCODED_ORDER);
            return new Table(file, number, cache, index, filter);
        } catch (IOException | RuntimeException e) {
            file.close();
            throw e;
        }
    }

    /** Whether this table may hold {@code userKey}; {@code false} means it certainly does not. */
    public boolean mayContain(byte[] userKey) {
        return BloomFilter.mayContain(filter, userKey);
    }

    /** The newest version of {@code userKey} with sequence at most {@code snapshot}, in this table only. */
    public Lookup get(byte[] userKey, long snapshot) throws IOException {
        if (!BloomFilter.mayContain(filter, userKey)) {
            return Lookup.ABSENT;
        }
        byte[] target = InternalKey.seekKey(userKey, snapshot).encode();
        KvIterator blocks = index.iterator();
        blocks.seek(target);
        if (!blocks.valid()) {
            return Lookup.ABSENT;
        }
        KvIterator entries = dataBlock(blocks.value(), true).iterator();
        entries.seek(target);
        if (!entries.valid() || !InternalKey.hasUserKey(entries.key(), userKey)) {
            return Lookup.ABSENT;
        }
        return InternalKey.typeOf(entries.key()) == ValueType.DELETION
                ? Lookup.DELETED
                : Lookup.found(entries.value());
    }

    /** Every entry in internal-key order, for a query: blocks it reads are kept in the cache. */
    public KvIterator iterator() {
        return new TwoLevelIterator(true);
    }

    /**
     * Every entry in internal-key order. With {@code fillCache} false, as for compaction, blocks already cached are
     * used but blocks read from the file are not kept, so one pass over a whole table does not push out the blocks
     * queries keep coming back to.
     */
    public KvIterator iterator(boolean fillCache) {
        return new TwoLevelIterator(fillCache);
    }

    @Override
    public void close() throws IOException {
        file.close();
    }

    /**
     * The data block an index entry points to, from the cache or else read, checked and parsed. Only a query's
     * reads are counted, and only a query's reads are kept.
     */
    private Block dataBlock(byte[] encodedHandle, boolean forQuery) throws IOException {
        BlockHandle handle = BlockHandle.decode(encodedHandle);
        Block block = cache.get(number, handle.offset());
        if (block != null) {
            if (forQuery) {
                cache.recordHit();
            }
            return block;
        }
        block = new Block(BlockIO.read(file, handle), InternalKey.ENCODED_ORDER);
        if (forQuery) {
            cache.recordMiss();
            cache.put(number, handle.offset(), block);
        }
        return block;
    }

    /** Walks the index, opening each data block in turn. */
    private final class TwoLevelIterator implements KvIterator {
        private final KvIterator blocks = index.iterator();
        private final boolean fillCache;
        private KvIterator entries;

        TwoLevelIterator(boolean fillCache) {
            this.fillCache = fillCache;
        }

        @Override
        public boolean valid() {
            return entries != null && entries.valid();
        }

        @Override
        public void seekToFirst() throws IOException {
            blocks.seekToFirst();
            openBlock();
            if (entries != null) {
                entries.seekToFirst();
            }
            skipExhaustedBlocks();
        }

        @Override
        public void seek(byte[] target) throws IOException {
            blocks.seek(target);
            openBlock();
            if (entries != null) {
                entries.seek(target);
            }
            skipExhaustedBlocks();
        }

        @Override
        public void next() throws IOException {
            if (!valid()) {
                throw new IllegalStateException("iterator is not at an entry");
            }
            entries.next();
            skipExhaustedBlocks();
        }

        @Override
        public byte[] key() {
            return entries.key();
        }

        @Override
        public byte[] value() {
            return entries.value();
        }

        private void openBlock() throws IOException {
            entries = blocks.valid() ? dataBlock(blocks.value(), fillCache).iterator() : null;
        }

        private void skipExhaustedBlocks() throws IOException {
            while (entries != null && !entries.valid()) {
                blocks.next();
                openBlock();
                if (entries != null) {
                    entries.seekToFirst();
                }
            }
        }
    }
}
