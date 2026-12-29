package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class BlockCacheTest {

    /** A real block whose contents are about {@code bytes} long. */
    static Block block(int bytes) throws CorruptionException {
        BlockBuilder builder = new BlockBuilder(16, InternalKey.ENCODED_ORDER);
        builder.add(new InternalKey(new byte[] {1}, 1, ValueType.VALUE).encode(), new byte[bytes]);
        return new Block(builder.finish(), InternalKey.ENCODED_ORDER);
    }

    /** {@code count} offsets in table 1 that all land in the same shard. */
    static List<Long> offsetsInOneShard(int count) {
        int shard = BlockCache.shardIndex(1, 0);
        List<Long> offsets = new ArrayList<>();
        for (long offset = 0; offsets.size() < count; offset += 4096) {
            if (BlockCache.shardIndex(1, offset) == shard) {
                offsets.add(offset);
            }
        }
        return offsets;
    }

    @Test
    void returnsWhatWasPutUnderItsTableAndOffset() throws CorruptionException {
        BlockCache cache = new BlockCache(1 << 20);
        Block block = block(100);
        cache.put(3, 4096, block);
        assertSame(block, cache.get(3, 4096));
        assertNull(cache.get(3, 0), "another offset");
        assertNull(cache.get(4, 4096), "another table");
        assertEquals(BlockCache.charge(block), cache.usedBytes());
    }

    @Test
    void evictsTheLeastRecentlyUsedBlockOnceItsShardIsFull() throws CorruptionException {
        Block block = block(1000);
        long charge = BlockCache.charge(block);
        // Room for exactly three blocks in each shard.
        BlockCache cache = new BlockCache(3 * charge * BlockCache.SHARDS);
        List<Long> offsets = offsetsInOneShard(4);
        cache.put(1, offsets.get(0), block);
        cache.put(1, offsets.get(1), block);
        cache.put(1, offsets.get(2), block);
        assertNotNull(cache.get(1, offsets.get(0)), "reading the oldest makes it the most recently used");
        cache.put(1, offsets.get(3), block);

        assertNotNull(cache.get(1, offsets.get(0)));
        assertNull(cache.get(1, offsets.get(1)), "now the least recently used, so it went");
        assertNotNull(cache.get(1, offsets.get(2)));
        assertNotNull(cache.get(1, offsets.get(3)));
        assertEquals(3 * charge, cache.usedBytes());
    }

    @Test
    void neverHoldsMoreThanItsCapacity() throws CorruptionException {
        BlockCache cache = new BlockCache(256 * 1024);
        Random random = new Random(5);
        for (int i = 0; i < 5_000; i++) {
            cache.put(random.nextInt(20), random.nextInt(1000) * 4096L, block(100 + random.nextInt(4000)));
            assertTrue(cache.usedBytes() <= cache.capacity(), "holds " + cache.usedBytes());
        }
        assertTrue(cache.usedBytes() > cache.capacity() / 2, "and does use it: " + cache.usedBytes());
    }

    @Test
    void putTwiceCountsTheBlockOnce() throws CorruptionException {
        BlockCache cache = new BlockCache(1 << 20);
        Block block = block(500);
        cache.put(1, 0, block);
        cache.put(1, 0, block(500));
        assertEquals(BlockCache.charge(block), cache.usedBytes());
    }

    @Test
    void aBlockLargerThanItsShardIsNotKept() throws CorruptionException {
        BlockCache cache = new BlockCache(BlockCache.SHARDS * 1024L);
        cache.put(1, 0, block(4000));
        assertNull(cache.get(1, 0));
        assertEquals(0, cache.usedBytes());
    }

    @Test
    void evictingATableDropsOnlyItsBlocks() throws CorruptionException {
        BlockCache cache = new BlockCache(1 << 20);
        Block block = block(200);
        for (long offset = 0; offset < 40 * 4096; offset += 4096) {
            cache.put(7, offset, block);
            cache.put(8, offset, block);
        }
        cache.evictTable(7);
        for (long offset = 0; offset < 40 * 4096; offset += 4096) {
            assertNull(cache.get(7, offset));
            assertNotNull(cache.get(8, offset));
        }
        assertEquals(40 * BlockCache.charge(block), cache.usedBytes());
    }

    @Test
    void sizeZeroKeepsNothing() throws CorruptionException {
        BlockCache cache = new BlockCache(0);
        cache.put(1, 0, block(10));
        assertNull(cache.get(1, 0));
        assertEquals(0, cache.usedBytes());
        assertThrows(IllegalArgumentException.class, () -> new BlockCache(-1));
    }

    @Test
    void manyReadersAndWritersAtOnceKeepItConsistent() throws Exception {
        BlockCache cache = new BlockCache(512 * 1024);
        Block block = block(1000);
        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                long seed = t;
                done.add(threads.submit(() -> {
                    Random random = new Random(seed);
                    for (int i = 0; i < 20_000; i++) {
                        long table = random.nextInt(4);
                        long offset = random.nextInt(2_000) * 4096L;
                        if (random.nextInt(4) == 0) {
                            cache.put(table, offset, block);
                        } else if (random.nextInt(1_000) == 0) {
                            cache.evictTable(table);
                        } else {
                            Block found = cache.get(table, offset);
                            if (found != null && found != block) {
                                throw new AssertionError("a block not put");
                            }
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> future : done) {
                future.get();
            }
        } finally {
            threads.shutdown();
        }
        assertTrue(cache.usedBytes() <= cache.capacity());
        assertEquals(0, cache.usedBytes() % BlockCache.charge(block), "whole blocks only");
    }
}
