package io.github.aadityauniyal.sediment.internal;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Builds one sorted block of key-value entries.
 *
 * <p>Sorted keys share long prefixes (for RearView: the same route or vehicle id), so each key stores only what
 * differs from the previous one:
 *
 * <pre>
 * entry:   [shared varint][unshared varint][valueLength varint][unshared key bytes][value]
 * block:   entry... [restart offset u32]... [restart count u32]
 * </pre>
 *
 * Every {@code restartInterval} entries a <em>restart point</em> stores its key in full ({@code shared = 0}) and
 * records its offset in the trailer. A reader binary-searches the restart points, then scans at most one interval.
 */
public final class BlockBuilder {

    private final int restartInterval;
    private final Comparator<byte[]> comparator;
    private final ByteWriter buffer = new ByteWriter(4096);
    private int[] restarts = new int[16];
    private int restartCount;
    private int sinceRestart;
    private int entries;
    private byte[] lastKey = new byte[0];
    private boolean finished;

    public BlockBuilder(int restartInterval, Comparator<byte[]> comparator) {
        if (restartInterval < 1) {
            throw new IllegalArgumentException("restart interval must be at least 1");
        }
        this.restartInterval = restartInterval;
        this.comparator = comparator;
        reset();
    }

    /** Adds an entry. Keys must arrive in strictly increasing order. */
    public void add(byte[] key, byte[] value) {
        if (finished) {
            throw new IllegalStateException("block already finished");
        }
        if (entries > 0 && comparator.compare(key, lastKey) <= 0) {
            throw new IllegalArgumentException("keys must be added in strictly increasing order");
        }
        int shared = 0;
        if (sinceRestart < restartInterval) {
            int limit = Math.min(key.length, lastKey.length);
            while (shared < limit && key[shared] == lastKey[shared]) {
                shared++;
            }
        } else {
            addRestart(buffer.size());
            sinceRestart = 0;
        }
        buffer.writeVarint32(shared)
                .writeVarint32(key.length - shared)
                .writeVarint32(value.length)
                .writeBytes(key, shared, key.length - shared)
                .writeBytes(value);
        lastKey = key;
        sinceRestart++;
        entries++;
    }

    /** Appends the restart trailer and returns the finished block. */
    public byte[] finish() {
        for (int i = 0; i < restartCount; i++) {
            buffer.writeFixed32(restarts[i]);
        }
        buffer.writeFixed32(restartCount);
        finished = true;
        return buffer.toByteArray();
    }

    /** Size the block would have if finished now. */
    public int estimatedSize() {
        return buffer.size() + 4 * restartCount + 4;
    }

    public boolean isEmpty() {
        return entries == 0;
    }

    public int entries() {
        return entries;
    }

    /** The last key added; meaningful only when not empty. */
    public byte[] lastKey() {
        return lastKey;
    }

    public void reset() {
        buffer.reset();
        restartCount = 0;
        addRestart(0);
        sinceRestart = 0;
        entries = 0;
        lastKey = new byte[0];
        finished = false;
    }

    private void addRestart(int offset) {
        if (restartCount == restarts.length) {
            restarts = Arrays.copyOf(restarts, restarts.length * 2);
        }
        restarts[restartCount++] = offset;
    }
}
