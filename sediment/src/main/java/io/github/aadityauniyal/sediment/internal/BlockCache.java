package io.github.aadityauniyal.sediment.internal;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Data blocks already read, checked and parsed, kept in memory so the next read of the same block costs neither a
 * file read nor a checksum. Shared by every table of one database.
 *
 * <p>A block is named by its table's file number and its offset in that file. File numbers are never reused while
 * the database is open, so a cached block can never stand for different bytes; a deleted table's blocks are
 * dropped at once so they free their memory rather than wait to age out.
 *
 * <p>The cache holds at most its capacity in bytes, counting each block's contents and a fixed overhead per
 * entry, and evicts the least recently used block first. It is split into shards, each with its own lock and an
 * equal share of the capacity, so readers on different blocks rarely wait for each other. A capacity of 0 keeps
 * nothing.
 */
public final class BlockCache {

    /** Rough cost of an entry beyond its block's contents: map node, key, the {@link Block} object. */
    static final int ENTRY_OVERHEAD = 96;
    static final int SHARDS = 16;

    private final long capacity;
    private final Shard[] shards = new Shard[SHARDS];
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();

    public BlockCache(long capacityBytes) {
        if (capacityBytes < 0) {
            throw new IllegalArgumentException("block cache size must not be negative: " + capacityBytes);
        }
        this.capacity = capacityBytes;
        for (int i = 0; i < SHARDS; i++) {
            shards[i] = new Shard(capacityBytes / SHARDS);
        }
    }

    /** The cached block at {@code offset} in table {@code table}, or {@code null}. Counts nothing. */
    public Block get(long table, long offset) {
        return capacity == 0 ? null : shard(table, offset).get(new Key(table, offset));
    }

    /** Keeps {@code block}, evicting the least recently used blocks of its shard as needed. */
    public void put(long table, long offset, Block block) {
        if (capacity > 0) {
            shard(table, offset).put(new Key(table, offset), block);
        }
    }

    /** Drops every block of {@code table}, once its file is deleted. */
    public void evictTable(long table) {
        if (capacity > 0) {
            for (Shard shard : shards) {
                shard.evictTable(table);
            }
        }
    }

    /** Records a read a query found in the cache. */
    void recordHit() {
        hits.increment();
    }

    /** Records a read a query had to make from the table file. */
    void recordMiss() {
        misses.increment();
    }

    public long capacity() {
        return capacity;
    }

    /** Bytes held now, by the same count the capacity limits. */
    public long usedBytes() {
        long used = 0;
        for (Shard shard : shards) {
            used += shard.used();
        }
        return used;
    }

    /** Block reads by queries that the cache answered. Compaction's reads are not counted. */
    public long hits() {
        return hits.sum();
    }

    /** Block reads by queries that went to the table file. */
    public long misses() {
        return misses.sum();
    }

    static long charge(Block block) {
        return block.size() + ENTRY_OVERHEAD;
    }

    private Shard shard(long table, long offset) {
        return shards[shardIndex(table, offset)];
    }

    /** Which shard holds a block; package-private so tests can put blocks in one shard on purpose. */
    static int shardIndex(long table, long offset) {
        long mixed = (table * 0x9E3779B97F4A7C15L) ^ offset;
        mixed ^= mixed >>> 29;
        return (int) (mixed & (SHARDS - 1));
    }

    private record Key(long table, long offset) {
    }

    /** One shard: an access-ordered map, so its first entry is always the least recently used. */
    private static final class Shard {
        private final long capacity;
        private final LinkedHashMap<Key, Block> blocks = new LinkedHashMap<>(16, 0.75f, true);
        private long used;

        Shard(long capacity) {
            this.capacity = capacity;
        }

        synchronized Block get(Key key) {
            return blocks.get(key);
        }

        synchronized void put(Key key, Block block) {
            long charge = charge(block);
            if (charge > capacity) {
                return;
            }
            Block old = blocks.put(key, block);
            if (old != null) {
                used -= charge(old);
            }
            used += charge;
            Iterator<Block> eldest = blocks.values().iterator();
            while (used > capacity) {
                used -= charge(eldest.next());
                eldest.remove();
            }
        }

        synchronized void evictTable(long table) {
            for (Iterator<Map.Entry<Key, Block>> it = blocks.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Key, Block> entry = it.next();
                if (entry.getKey().table() == table) {
                    used -= charge(entry.getValue());
                    it.remove();
                }
            }
        }

        synchronized long used() {
            return used;
        }
    }
}
