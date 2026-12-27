package io.github.aadityauniyal.sediment.internal;

import java.util.List;

/**
 * A Bloom filter over user keys: answers "definitely not in this table" without reading any data block.
 *
 * <p>Layout: the bit array, then one byte holding the number of hash probes {@code k}. Probes use double hashing
 * from a single 32-bit MurmurHash3: probe {@code i} sets bit {@code (h + i * delta) mod bits}, with
 * {@code delta} a rotation of {@code h}. With 10 bits per key and {@code k = 7} the expected false-positive rate is
 * about 1%.
 */
public final class BloomFilter {

    private static final int SEED = 0xbc9f1d34;

    private BloomFilter() {
    }

    public static byte[] build(List<byte[]> keys, int bitsPerKey) {
        if (bitsPerKey < 1) {
            throw new IllegalArgumentException("bits per key must be at least 1");
        }
        int probes = Math.max(1, Math.min(30, (int) Math.round(bitsPerKey * Math.log(2))));
        long bitCount = Math.max(64, (long) keys.size() * bitsPerKey);
        int byteCount = (int) ((bitCount + 7) / 8);
        bitCount = (long) byteCount * 8;

        byte[] filter = new byte[byteCount + 1];
        filter[byteCount] = (byte) probes;
        for (byte[] key : keys) {
            int h = murmur3(key, SEED);
            int delta = Integer.rotateRight(h, 17);
            for (int i = 0; i < probes; i++) {
                long bit = Integer.toUnsignedLong(h) % bitCount;
                filter[(int) (bit >>> 3)] |= (byte) (1 << (bit & 7));
                h += delta;
            }
        }
        return filter;
    }

    /** False only if {@code key} was certainly not among the keys the filter was built from. */
    public static boolean mayContain(byte[] filter, byte[] key) {
        if (filter.length < 2) {
            return true;
        }
        int byteCount = filter.length - 1;
        int probes = filter[byteCount];
        if (probes < 1 || probes > 30) {
            // Not a layout this code wrote: answer safely rather than wrongly.
            return true;
        }
        long bitCount = (long) byteCount * 8;
        int h = murmur3(key, SEED);
        int delta = Integer.rotateRight(h, 17);
        for (int i = 0; i < probes; i++) {
            long bit = Integer.toUnsignedLong(h) % bitCount;
            if ((filter[(int) (bit >>> 3)] & (1 << (bit & 7))) == 0) {
                return false;
            }
            h += delta;
        }
        return true;
    }

    /** MurmurHash3, x86 32-bit variant. */
    static int murmur3(byte[] data, int seed) {
        final int c1 = 0xcc9e2d51;
        final int c2 = 0x1b873593;
        int h = seed;
        int length = data.length;
        int blocksEnd = length & ~3;
        for (int i = 0; i < blocksEnd; i += 4) {
            int k = (data[i] & 0xFF) | ((data[i + 1] & 0xFF) << 8) | ((data[i + 2] & 0xFF) << 16)
                    | (data[i + 3] << 24);
            k *= c1;
            k = Integer.rotateLeft(k, 15);
            k *= c2;
            h ^= k;
            h = Integer.rotateLeft(h, 13);
            h = h * 5 + 0xe6546b64;
        }
        int tail = length & 3;
        if (tail > 0) {
            int k = 0;
            if (tail == 3) {
                k ^= (data[blocksEnd + 2] & 0xFF) << 16;
            }
            if (tail >= 2) {
                k ^= (data[blocksEnd + 1] & 0xFF) << 8;
            }
            k ^= data[blocksEnd] & 0xFF;
            k *= c1;
            k = Integer.rotateLeft(k, 15);
            k *= c2;
            h ^= k;
        }
        h ^= length;
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return h;
    }
}
