package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;

/** Whether an internal entry sets a value or deletes the key (a tombstone). */
public enum ValueType {
    DELETION(0),
    VALUE(1);

    /** The type with the highest code; used to build seek keys that sort before every entry at a sequence. */
    public static final ValueType FOR_SEEK = VALUE;

    private final int code;

    ValueType(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static ValueType fromCode(int code) throws CorruptionException {
        switch (code) {
            case 0:
                return DELETION;
            case 1:
                return VALUE;
            default:
                throw new CorruptionException("unknown value type " + code);
        }
    }
}
