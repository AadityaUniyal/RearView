package io.github.aadityauniyal.sediment;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Ordering and formatting for the byte-array keys Sediment stores.
 *
 * <p>Keys are ordered by <em>unsigned</em> lexicographic comparison: bytes are compared as values 0 to 255, and
 * when one key is a prefix of the other, the shorter key comes first. Java's {@code byte} is signed, so a naive
 * comparison would put {@code 0x80} before {@code 0x7F}. Big-endian numbers in keys only sort correctly when
 * compared unsigned, which is what lets a time range become one contiguous scan.
 */
public final class Bytes {

    /** Unsigned lexicographic order. The single order used everywhere in the engine. */
    public static final Comparator<byte[]> COMPARATOR = Bytes::compare;

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private Bytes() {
    }

    /**
     * Compares two keys in unsigned lexicographic order.
     *
     * @return a negative number, zero or a positive number as {@code a} sorts before, equal to or after {@code b}
     */
    public static int compare(byte[] a, byte[] b) {
        return Arrays.compareUnsigned(a, b);
    }

    /** Lower-case hexadecimal, for error messages and debugging. */
    public static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[2 * i] = HEX[v >>> 4];
            out[2 * i + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
