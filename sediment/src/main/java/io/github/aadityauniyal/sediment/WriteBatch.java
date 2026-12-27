package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.internal.ByteReader;
import io.github.aadityauniyal.sediment.internal.ByteWriter;
import io.github.aadityauniyal.sediment.internal.ValueType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Puts and deletes applied all together or not at all.
 *
 * <p>A batch becomes one write-ahead log record, so after a crash either every operation in it is recovered or
 * none is. Operations apply in the order they were added; a later operation on the same key wins. Keys and values
 * are copied when added, so the caller may reuse its arrays.
 */
public final class WriteBatch {

    private final List<Op> ops = new ArrayList<>();
    private long approximateBytes;

    public WriteBatch put(byte[] key, byte[] value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        ops.add(new Op(ValueType.VALUE, key.clone(), value.clone()));
        approximateBytes += key.length + value.length + 10;
        return this;
    }

    public WriteBatch delete(byte[] key) {
        Objects.requireNonNull(key, "key");
        ops.add(new Op(ValueType.DELETION, key.clone(), null));
        approximateBytes += key.length + 5;
        return this;
    }

    public int count() {
        return ops.size();
    }

    public boolean isEmpty() {
        return ops.isEmpty();
    }

    public long approximateBytes() {
        return approximateBytes;
    }

    public void clear() {
        ops.clear();
        approximateBytes = 0;
    }

    List<Op> ops() {
        return Collections.unmodifiableList(ops);
    }

    /**
     * Log record payload: {@code sequence u64, count u32}, then per operation {@code type u8, key} and, for a put,
     * {@code value}, each key and value prefixed with a varint length. Operation {@code i} gets sequence
     * {@code sequence + i}.
     */
    byte[] encode(long sequence) {
        ByteWriter writer = new ByteWriter((int) Math.min(Integer.MAX_VALUE - 16, approximateBytes + 12));
        writer.writeFixed64(sequence).writeFixed32(ops.size());
        for (Op op : ops) {
            writer.writeByte(op.type.code()).writeLengthPrefixed(op.key);
            if (op.type == ValueType.VALUE) {
                writer.writeLengthPrefixed(op.value);
            }
        }
        return writer.toByteArray();
    }

    static Decoded decode(byte[] payload) throws CorruptionException {
        ByteReader reader = new ByteReader(payload);
        long sequence = reader.readFixed64();
        int count = reader.readFixed32();
        if (count < 0 || count > payload.length) {
            throw new CorruptionException("impossible operation count " + count);
        }
        WriteBatch batch = new WriteBatch();
        for (int i = 0; i < count; i++) {
            ValueType type = ValueType.fromCode(reader.readByte());
            byte[] key = reader.readLengthPrefixed();
            if (type == ValueType.VALUE) {
                batch.ops.add(new Op(type, key, reader.readLengthPrefixed()));
            } else {
                batch.ops.add(new Op(type, key, null));
            }
        }
        if (reader.hasRemaining()) {
            throw new CorruptionException(reader.remaining() + " unexpected bytes after the last operation");
        }
        return new Decoded(sequence, batch);
    }

    static final class Op {
        final ValueType type;
        final byte[] key;
        final byte[] value;

        Op(ValueType type, byte[] key, byte[] value) {
            this.type = type;
            this.key = key;
            this.value = value;
        }
    }

    static final class Decoded {
        final long sequence;
        final WriteBatch batch;

        Decoded(long sequence, WriteBatch batch) {
            this.sequence = sequence;
            this.batch = batch;
        }
    }
}
