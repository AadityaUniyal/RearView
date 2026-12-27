package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.Bytes;
import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.Arrays;
import java.util.Comparator;

/**
 * A user key tagged with the sequence number of the write that produced it and whether it is a value or a
 * tombstone.
 *
 * <p>Ordering is: user key ascending, then sequence <em>descending</em>, then type descending. All versions of a
 * key sit together with the newest first, so a lookup at snapshot {@code s} seeks to {@code (key, s)} and the
 * first entry it meets for that key is the newest one visible at {@code s}.
 *
 * <p>Encoded form, used in files: the user key followed by a big-endian u64 holding
 * {@code sequence << 8 | type}. Sequences therefore have 56 bits.
 */
public final class InternalKey implements Comparable<InternalKey> {

    public static final long MAX_SEQUENCE = (1L << 56) - 1;

    /** The same order as {@link #compareTo}, applied directly to encoded keys without decoding them. */
    public static final Comparator<byte[]> ENCODED_ORDER = InternalKey::compareEncoded;

    public static int compareEncoded(byte[] a, byte[] b) {
        int byKey = Arrays.compareUnsigned(a, 0, a.length - 8, b, 0, b.length - 8);
        if (byKey != 0) {
            return byKey;
        }
        // The tag is sequence << 8 | type; a larger tag sorts first. Compare unsigned: large sequences set the top bit.
        return Long.compareUnsigned(tag(b), tag(a));
    }

    /** The user key part of an encoded internal key. */
    public static byte[] userKeyOf(byte[] encoded) {
        return Arrays.copyOf(encoded, encoded.length - 8);
    }

    /** Whether an encoded internal key belongs to {@code userKey}. */
    public static boolean hasUserKey(byte[] encoded, byte[] userKey) {
        return encoded.length - 8 == userKey.length
                && Arrays.equals(encoded, 0, userKey.length, userKey, 0, userKey.length);
    }

    public static long sequenceOf(byte[] encoded) {
        return tag(encoded) >>> 8;
    }

    public static ValueType typeOf(byte[] encoded) throws CorruptionException {
        return ValueType.fromCode((int) (tag(encoded) & 0xFF));
    }

    private static long tag(byte[] encoded) {
        int at = encoded.length - 8;
        long tag = 0;
        for (int i = 0; i < 8; i++) {
            tag = (tag << 8) | (encoded[at + i] & 0xFF);
        }
        return tag;
    }

    private final byte[] userKey;
    private final long sequence;
    private final ValueType type;

    public InternalKey(byte[] userKey, long sequence, ValueType type) {
        if (sequence < 0 || sequence > MAX_SEQUENCE) {
            throw new IllegalArgumentException("sequence out of range: " + sequence);
        }
        this.userKey = userKey;
        this.sequence = sequence;
        this.type = type;
    }

    /** The smallest internal key for {@code userKey} visible at {@code snapshot}: where a lookup starts. */
    public static InternalKey seekKey(byte[] userKey, long snapshot) {
        return new InternalKey(userKey, snapshot, ValueType.FOR_SEEK);
    }

    public byte[] userKey() {
        return userKey;
    }

    public long sequence() {
        return sequence;
    }

    public ValueType type() {
        return type;
    }

    @Override
    public int compareTo(InternalKey other) {
        int byKey = Bytes.compare(userKey, other.userKey);
        if (byKey != 0) {
            return byKey;
        }
        int bySequence = Long.compare(other.sequence, sequence);
        if (bySequence != 0) {
            return bySequence;
        }
        return Integer.compare(other.type.code(), type.code());
    }

    public byte[] encode() {
        return new ByteWriter(userKey.length + 8)
                .writeBytes(userKey)
                .writeFixed64(sequence << 8 | type.code())
                .toByteArray();
    }

    public static InternalKey decode(byte[] encoded) throws CorruptionException {
        if (encoded.length < 8) {
            throw new CorruptionException("internal key shorter than its 8-byte tag");
        }
        ByteReader reader = new ByteReader(encoded);
        byte[] userKey = reader.readBytes(encoded.length - 8);
        long tag = reader.readFixed64();
        return new InternalKey(userKey, tag >>> 8, ValueType.fromCode((int) (tag & 0xFF)));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof InternalKey && compareTo((InternalKey) o) == 0;
    }

    @Override
    public int hashCode() {
        return 31 * (31 * Arrays.hashCode(userKey) + Long.hashCode(sequence)) + type.hashCode();
    }

    @Override
    public String toString() {
        return Bytes.toHex(userKey) + "@" + sequence + ":" + type;
    }
}
