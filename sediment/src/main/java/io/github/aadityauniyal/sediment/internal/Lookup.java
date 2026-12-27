package io.github.aadityauniyal.sediment.internal;

/**
 * Result of looking a key up in one source (a memtable or a table): found with a value, deleted by a tombstone,
 * or not in this source at all. Only {@link State#ABSENT} means "keep looking in older sources".
 */
public final class Lookup {

    public static final Lookup ABSENT = new Lookup(State.ABSENT, null);
    public static final Lookup DELETED = new Lookup(State.DELETED, null);

    public enum State { FOUND, DELETED, ABSENT }

    private final State state;
    private final byte[] value;

    private Lookup(State state, byte[] value) {
        this.state = state;
        this.value = value;
    }

    public static Lookup found(byte[] value) {
        return new Lookup(State.FOUND, value);
    }

    public State state() {
        return state;
    }

    /** The value when {@link State#FOUND}, otherwise {@code null}. */
    public byte[] value() {
        return value;
    }
}
