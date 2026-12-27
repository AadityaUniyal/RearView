package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BloomFilterTest {

    @Test
    void murmur3MatchesPublishedValues() {
        assertEquals(0, BloomFilter.murmur3(new byte[0], 0));
        assertEquals(0x514E28B7, BloomFilter.murmur3(new byte[0], 1));
        assertEquals(0xBA6BD213, BloomFilter.murmur3(utf8("test"), 0));
        assertEquals(0x2FA826CD,
                BloomFilter.murmur3(utf8("The quick brown fox jumps over the lazy dog"), 0x9747b28c));
    }

    @Test
    void neverDeniesAKeyItWasBuiltFrom() {
        for (int count : new int[] {0, 1, 7, 100, 10_000}) {
            List<byte[]> keys = keys(0, count);
            byte[] filter = BloomFilter.build(keys, 10);
            for (byte[] key : keys) {
                assertTrue(BloomFilter.mayContain(filter, key), "false negative with " + count + " keys");
            }
        }
    }

    @Test
    void falsePositiveRateIsAboutOnePercentAtTenBitsPerKey() {
        byte[] filter = BloomFilter.build(keys(0, 10_000), 10);
        int falsePositives = 0;
        int probes = 100_000;
        for (byte[] absent : keys(1_000_000, probes)) {
            if (BloomFilter.mayContain(filter, absent)) {
                falsePositives++;
            }
        }
        double rate = (double) falsePositives / probes;
        // Theory gives about 0.8% for 10 bits per key and 7 probes; allow some slack, but not much.
        assertTrue(rate < 0.02, "false-positive rate " + rate);
    }

    @Test
    void fewerBitsPerKeyMeansMoreFalsePositives() {
        List<byte[]> present = keys(0, 5_000);
        List<byte[]> absent = keys(1_000_000, 20_000);
        double loose = rate(BloomFilter.build(present, 4), absent);
        double tight = rate(BloomFilter.build(present, 16), absent);
        assertTrue(loose > tight, "4 bits/key: " + loose + ", 16 bits/key: " + tight);
    }

    @Test
    void unknownLayoutsAnswerMaybe() {
        assertTrue(BloomFilter.mayContain(new byte[0], utf8("x")));
        assertTrue(BloomFilter.mayContain(new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 99}, utf8("x")));
        assertThrows(IllegalArgumentException.class, () -> BloomFilter.build(keys(0, 1), 0));
    }

    @Test
    void anEmptyFilterDeniesEverything() {
        byte[] filter = BloomFilter.build(List.of(), 10);
        assertFalse(BloomFilter.mayContain(filter, utf8("anything")));
    }

    private static double rate(byte[] filter, List<byte[]> absent) {
        long hits = absent.stream().filter(k -> BloomFilter.mayContain(filter, k)).count();
        return (double) hits / absent.size();
    }

    /** Keys shaped like RearView's: a prefix plus a big-endian number, so neighbours differ by little. */
    private static List<byte[]> keys(long start, int count) {
        List<byte[]> keys = new ArrayList<>(count);
        for (long i = start; i < start + count; i++) {
            keys.add(ByteBuffer.allocate(12).put(utf8("veh:")).putLong(i).array());
        }
        return keys;
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
