package io.github.aadityauniyal.sediment;

import java.util.List;

/**
 * Counters and sizes describing the engine since the database was opened, taken together at one moment.
 *
 * <ul>
 *   <li><b>Write amplification</b>: bytes written to disk (log, flushes and compactions) per byte of user data.
 *       The price of keeping data sorted on disk.</li>
 *   <li><b>Space amplification</b>: bytes in all table files per byte in the deepest non-empty level. That level
 *       holds most of the data, nearly all of it live, so this estimates the space taken by old versions,
 *       tombstones and copies not yet compacted away.</li>
 * </ul>
 */
public final class EngineStats {

    private final List<Long> filesPerLevel;
    private final List<Long> bytesPerLevel;
    private final long userBytesWritten;
    private final long logBytesWritten;
    private final long flushBytesWritten;
    private final long compactionBytesRead;
    private final long compactionBytesWritten;
    private final long flushes;
    private final long compactions;
    private final long writesDelayed;
    private final long waitsForFlush;
    private final long waitsForCompaction;
    private final long stallMillis;
    private final long tableProbes;
    private final long filterSkips;
    private final long blockCacheHits;
    private final long blockCacheMisses;
    private final long blockCacheBytes;
    private final long blockCacheCapacity;

    EngineStats(List<Long> filesPerLevel, List<Long> bytesPerLevel, long userBytesWritten, long logBytesWritten,
            long flushBytesWritten, long compactionBytesRead, long compactionBytesWritten, long flushes,
            long compactions, long writesDelayed, long waitsForFlush, long waitsForCompaction, long stallMillis,
            long tableProbes, long filterSkips, long blockCacheHits, long blockCacheMisses, long blockCacheBytes,
            long blockCacheCapacity) {
        this.filesPerLevel = List.copyOf(filesPerLevel);
        this.bytesPerLevel = List.copyOf(bytesPerLevel);
        this.userBytesWritten = userBytesWritten;
        this.logBytesWritten = logBytesWritten;
        this.flushBytesWritten = flushBytesWritten;
        this.compactionBytesRead = compactionBytesRead;
        this.compactionBytesWritten = compactionBytesWritten;
        this.flushes = flushes;
        this.compactions = compactions;
        this.writesDelayed = writesDelayed;
        this.waitsForFlush = waitsForFlush;
        this.waitsForCompaction = waitsForCompaction;
        this.stallMillis = stallMillis;
        this.tableProbes = tableProbes;
        this.filterSkips = filterSkips;
        this.blockCacheHits = blockCacheHits;
        this.blockCacheMisses = blockCacheMisses;
        this.blockCacheBytes = blockCacheBytes;
        this.blockCacheCapacity = blockCacheCapacity;
    }

    /** Number of table files in each level, level 0 first. */
    public List<Long> filesPerLevel() {
        return filesPerLevel;
    }

    /** Bytes of table files in each level, level 0 first. */
    public List<Long> bytesPerLevel() {
        return bytesPerLevel;
    }

    public long tableBytes() {
        long total = 0;
        for (long bytes : bytesPerLevel) {
            total += bytes;
        }
        return total;
    }

    /** Keys and values handed to the database, in bytes. */
    public long userBytesWritten() {
        return userBytesWritten;
    }

    public long logBytesWritten() {
        return logBytesWritten;
    }

    public long flushBytesWritten() {
        return flushBytesWritten;
    }

    public long compactionBytesRead() {
        return compactionBytesRead;
    }

    public long compactionBytesWritten() {
        return compactionBytesWritten;
    }

    public long flushes() {
        return flushes;
    }

    /** Compactions that rewrote files; moving a file down a level without rewriting it counts too. */
    public long compactions() {
        return compactions;
    }

    public long writesDelayed() {
        return writesDelayed;
    }

    public long waitsForFlush() {
        return waitsForFlush;
    }

    public long waitsForCompaction() {
        return waitsForCompaction;
    }

    /** Total time writes spent held back, in milliseconds. */
    public long stallMillis() {
        return stallMillis;
    }

    /** Table files a point lookup considered, because the key fell within their range. */
    public long tableProbes() {
        return tableProbes;
    }

    /** Of those, the ones the Bloom filter ruled out without reading a data block. */
    public long filterSkips() {
        return filterSkips;
    }

    /** Data blocks queries needed that the block cache already held. Compaction's reads are not counted. */
    public long blockCacheHits() {
        return blockCacheHits;
    }

    /** Data blocks queries needed that had to be read from a table file. */
    public long blockCacheMisses() {
        return blockCacheMisses;
    }

    /** Memory the block cache holds now, counted as its limit counts it. */
    public long blockCacheBytes() {
        return blockCacheBytes;
    }

    /** The block cache's limit; 0 when it is off. */
    public long blockCacheCapacity() {
        return blockCacheCapacity;
    }

    /** Share of queries' block reads the cache answered; {@code 0} before any. */
    public double blockCacheHitRatio() {
        long reads = blockCacheHits + blockCacheMisses;
        return reads == 0 ? 0 : (double) blockCacheHits / reads;
    }

    /** Bytes written to disk per byte of user data; {@code 0} before any write. */
    public double writeAmplification() {
        if (userBytesWritten == 0) {
            return 0;
        }
        return (double) (logBytesWritten + flushBytesWritten + compactionBytesWritten) / userBytesWritten;
    }

    /** Bytes in all tables per byte in the deepest non-empty level; {@code 0} with no tables. */
    public double spaceAmplification() {
        for (int level = bytesPerLevel.size() - 1; level >= 0; level--) {
            if (bytesPerLevel.get(level) > 0) {
                return (double) tableBytes() / bytesPerLevel.get(level);
            }
        }
        return 0;
    }

    @Override
    public String toString() {
        return String.format("files per level %s, %d table bytes, write amplification %.2f, space amplification "
                + "%.2f, %d flushes, %d compactions, %d writes delayed, %d waits for flush, %d for compaction, "
                + "%d ms stalled, %d of %d table probes skipped by the filter, block cache %d hits and %d misses "
                + "(%.1f%%), %d of %d bytes",
                filesPerLevel, tableBytes(), writeAmplification(), spaceAmplification(), flushes, compactions,
                writesDelayed, waitsForFlush, waitsForCompaction, stallMillis, filterSkips, tableProbes,
                blockCacheHits, blockCacheMisses, 100 * blockCacheHitRatio(), blockCacheBytes, blockCacheCapacity);
    }
}
