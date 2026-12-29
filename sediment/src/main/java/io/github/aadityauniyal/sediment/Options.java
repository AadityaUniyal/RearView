package io.github.aadityauniyal.sediment;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/** Settings for opening a database. Immutable: each {@code with...} method returns a changed copy. */
public final class Options {

    private SyncMode syncMode = SyncMode.EVERY_BATCH;
    private long memtableBytes = 4L << 20;
    private int blockSize = 4096;
    private int restartInterval = 16;
    private int bloomBitsPerKey = 10;
    private long blockCacheBytes = 8L << 20;
    private boolean backgroundWork = true;
    private int levelZeroCompactionTrigger = 4;
    private int levelZeroSlowdownTrigger = 8;
    private int levelZeroStopTrigger = 12;
    private long levelOneBytes = 10L << 20;
    private int levelSizeMultiplier = 10;
    private long targetFileBytes = 2L << 20;
    private CompactionFilter compactionFilter;
    private Duration maxFileAge;
    private Clock clock = Clock.systemUTC();
    /** A planted bug for the negative-control tests; never set outside them. */
    private boolean dropTombstonesEarly;

    private Options() {
    }

    private Options copy() {
        Options copy = new Options();
        copy.syncMode = syncMode;
        copy.memtableBytes = memtableBytes;
        copy.blockSize = blockSize;
        copy.restartInterval = restartInterval;
        copy.bloomBitsPerKey = bloomBitsPerKey;
        copy.blockCacheBytes = blockCacheBytes;
        copy.backgroundWork = backgroundWork;
        copy.levelZeroCompactionTrigger = levelZeroCompactionTrigger;
        copy.levelZeroSlowdownTrigger = levelZeroSlowdownTrigger;
        copy.levelZeroStopTrigger = levelZeroStopTrigger;
        copy.levelOneBytes = levelOneBytes;
        copy.levelSizeMultiplier = levelSizeMultiplier;
        copy.targetFileBytes = targetFileBytes;
        copy.compactionFilter = compactionFilter;
        copy.maxFileAge = maxFileAge;
        copy.clock = clock;
        copy.dropTombstonesEarly = dropTombstonesEarly;
        return copy;
    }

    /**
     * Every write synced before it returns; 4 MiB memtables; flushes and compactions on a background thread;
     * 4 KiB blocks with a restart point every 16 keys; Bloom filters at 10 bits per key; an 8 MiB block cache;
     * level 0 compacted at 4 files; level 1 holding 10 MiB and each deeper level 10 times more; table files of
     * about 2 MiB.
     */
    public static Options defaults() {
        return new Options();
    }

    public Options withSyncMode(SyncMode mode) {
        Options copy = copy();
        copy.syncMode = Objects.requireNonNull(mode, "mode");
        return copy;
    }

    /** Approximate memtable size at which it is frozen and flushed to a table. */
    public Options withMemtableBytes(long bytes) {
        requirePositive(bytes, "memtable size");
        Options copy = copy();
        copy.memtableBytes = bytes;
        return copy;
    }

    public Options withBlockSize(int bytes) {
        if (bytes < 64) {
            throw new IllegalArgumentException("block size must be at least 64 bytes");
        }
        Options copy = copy();
        copy.blockSize = bytes;
        return copy;
    }

    public Options withBloomBitsPerKey(int bits) {
        requirePositive(bits, "bloom filter bits per key");
        Options copy = copy();
        copy.bloomBitsPerKey = bits;
        return copy;
    }

    /**
     * Memory for data blocks already read, so reading them again needs no file read and no checksum. Counts each
     * block's contents and a small overhead per block. 0 turns the cache off.
     */
    public Options withBlockCacheBytes(long bytes) {
        if (bytes < 0) {
            throw new IllegalArgumentException("block cache size must not be negative");
        }
        Options copy = copy();
        copy.blockCacheBytes = bytes;
        return copy;
    }

    /**
     * Whether flushes and compactions run on a background thread (the default) or in the writing thread. Running
     * them in the writing thread makes every run repeatable, which the crash tests need; it also makes the write
     * that triggers them slow.
     */
    public Options withBackgroundWork(boolean background) {
        Options copy = copy();
        copy.backgroundWork = background;
        return copy;
    }

    /** Number of level-0 files at which level 0 is compacted into level 1. */
    public Options withLevelZeroCompactionTrigger(int files) {
        requirePositive(files, "level-0 compaction trigger");
        Options copy = copy();
        copy.levelZeroCompactionTrigger = files;
        return copy;
    }

    /**
     * Number of level-0 files at which each write is delayed by about a millisecond, giving compaction time to
     * catch up before writes have to stop.
     */
    public Options withLevelZeroSlowdownTrigger(int files) {
        requirePositive(files, "level-0 slowdown trigger");
        Options copy = copy();
        copy.levelZeroSlowdownTrigger = files;
        return copy;
    }

    /**
     * Number of level-0 files at which writes wait for compaction. Every read may have to look in every level-0
     * file, so this bounds how slow reads can get.
     */
    public Options withLevelZeroStopTrigger(int files) {
        requirePositive(files, "level-0 stop trigger");
        Options copy = copy();
        copy.levelZeroStopTrigger = files;
        return copy;
    }

    /** Target size of level 1; level {@code n} targets this times the multiplier to the power {@code n - 1}. */
    public Options withLevelOneBytes(long bytes) {
        requirePositive(bytes, "level-1 size");
        Options copy = copy();
        copy.levelOneBytes = bytes;
        return copy;
    }

    public Options withLevelSizeMultiplier(int multiplier) {
        if (multiplier < 2) {
            throw new IllegalArgumentException("level size multiplier must be at least 2");
        }
        Options copy = copy();
        copy.levelSizeMultiplier = multiplier;
        return copy;
    }

    /** Size at which compaction starts a new output file. */
    public Options withTargetFileBytes(long bytes) {
        requirePositive(bytes, "target file size");
        Options copy = copy();
        copy.targetFileBytes = bytes;
        return copy;
    }

    /** A filter compaction applies to entries it rewrites; {@code null}, the default, for none. */
    public Options withCompactionFilter(CompactionFilter filter) {
        Options copy = copy();
        copy.compactionFilter = filter;
        return copy;
    }

    /**
     * Rewrites any table file older than {@code age} when no level needs compacting, so that dropped versions,
     * tombstones and the compaction filter reach data in levels that are otherwise never compacted. {@code null},
     * the default, turns this off. Checked after each flush and at open.
     */
    public Options withMaxFileAge(Duration age) {
        if (age != null && (age.isNegative() || age.isZero())) {
            throw new IllegalArgumentException("maximum file age must be positive");
        }
        Options copy = copy();
        copy.maxFileAge = age;
        return copy;
    }

    /** The clock that dates table files; tests replace it. */
    public Options withClock(Clock clock) {
        Options copy = copy();
        copy.clock = Objects.requireNonNull(clock, "clock");
        return copy;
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

    public long blockCacheBytes() {
        return blockCacheBytes;
    }

    public boolean backgroundWork() {
        return backgroundWork;
    }

    public int levelZeroCompactionTrigger() {
        return levelZeroCompactionTrigger;
    }

    public int levelZeroSlowdownTrigger() {
        return levelZeroSlowdownTrigger;
    }

    public int levelZeroStopTrigger() {
        return levelZeroStopTrigger;
    }

    public long levelOneBytes() {
        return levelOneBytes;
    }

    public int levelSizeMultiplier() {
        return levelSizeMultiplier;
    }

    public long targetFileBytes() {
        return targetFileBytes;
    }

    /** The compaction filter, or {@code null}. */
    public CompactionFilter compactionFilter() {
        return compactionFilter;
    }

    /** The maximum age of a table file before it is rewritten, or {@code null} for none. */
    public Duration maxFileAge() {
        return maxFileAge;
    }

    public Clock clock() {
        return clock;
    }

    /** Target size of {@code level}, for levels 1 and deeper. */
    public long maxBytesForLevel(int level) {
        if (level < 1) {
            throw new IllegalArgumentException("level 0 is sized by file count");
        }
        double bytes = levelOneBytes;
        for (int i = 1; i < level; i++) {
            bytes *= levelSizeMultiplier;
        }
        return bytes >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) bytes;
    }

    /**
     * Plants a bug for the negative-control tests: compaction drops tombstones even when a deeper level may still
     * hold the key, so deleted values can come back. Package-private so that only tests in this package reach it.
     */
    Options withTombstonesDroppedEarlyForTesting() {
        Options copy = copy();
        copy.dropTombstonesEarly = true;
        return copy;
    }

    boolean dropsTombstonesEarly() {
        return dropTombstonesEarly;
    }

    private static void requirePositive(long value, String what) {
        if (value < 1) {
            throw new IllegalArgumentException(what + " must be positive");
        }
    }
}
