package io.github.aadityauniyal.sediment;

import java.util.Objects;

/** Settings for opening a database. Immutable: each {@code with...} method returns a changed copy. */
public final class Options {

    private final SyncMode syncMode;
    private final long memtableBytes;
    private final int blockSize;
    private final int restartInterval;
    private final int bloomBitsPerKey;
    private final boolean backgroundFlush;

    private Options(SyncMode syncMode, long memtableBytes, int blockSize, int restartInterval, int bloomBitsPerKey,
            boolean backgroundFlush) {
        this.syncMode = syncMode;
        this.memtableBytes = memtableBytes;
        this.blockSize = blockSize;
        this.restartInterval = restartInterval;
        this.bloomBitsPerKey = bloomBitsPerKey;
        this.backgroundFlush = backgroundFlush;
    }

    /**
     * Every write synced before it returns; 4 MiB memtables flushed on a background thread; 4 KiB blocks with a
     * restart point every 16 keys; Bloom filters at 10 bits per key.
     */
    public static Options defaults() {
        return new Options(SyncMode.EVERY_BATCH, 4L << 20, 4096, 16, 10, true);
    }

    public Options withSyncMode(SyncMode mode) {
        return new Options(Objects.requireNonNull(mode, "mode"), memtableBytes, blockSize, restartInterval,
                bloomBitsPerKey, backgroundFlush);
    }

    /** Approximate memtable size at which it is frozen and flushed to a table. */
    public Options withMemtableBytes(long bytes) {
        if (bytes < 1) {
            throw new IllegalArgumentException("memtable size must be positive");
        }
        return new Options(syncMode, bytes, blockSize, restartInterval, bloomBitsPerKey, backgroundFlush);
    }

    public Options withBlockSize(int bytes) {
        if (bytes < 64) {
            throw new IllegalArgumentException("block size must be at least 64 bytes");
        }
        return new Options(syncMode, memtableBytes, bytes, restartInterval, bloomBitsPerKey, backgroundFlush);
    }

    public Options withBloomBitsPerKey(int bits) {
        if (bits < 1) {
            throw new IllegalArgumentException("bloom filter needs at least 1 bit per key");
        }
        return new Options(syncMode, memtableBytes, blockSize, restartInterval, bits, backgroundFlush);
    }

    /**
     * Whether flushes run on a background thread (the default) or in the writing thread. Flushing in the writing
     * thread makes every run repeatable, which the crash tests need; it also makes the write that triggers a flush
     * slow.
     */
    public Options withBackgroundFlush(boolean background) {
        return new Options(syncMode, memtableBytes, blockSize, restartInterval, bloomBitsPerKey, background);
    }

    public SyncMode syncMode() {
        return syncMode;
    }

    public long memtableBytes() {
        return memtableBytes;
    }

    public int blockSize() {
        return blockSize;
    }

    public int restartInterval() {
        return restartInterval;
    }

    public int bloomBitsPerKey() {
        return bloomBitsPerKey;
    }

    public boolean backgroundFlush() {
        return backgroundFlush;
    }
}
