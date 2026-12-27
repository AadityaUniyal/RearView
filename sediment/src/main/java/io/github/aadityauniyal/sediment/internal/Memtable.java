package io.github.aadityauniyal.sediment.internal;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The newest writes, held in memory in internal-key order until they are flushed to an SSTable.
 *
 * <p>A concurrent skip list lets readers search while the single writer adds entries, without locks. Entries are
 * never removed or overwritten: a delete adds a tombstone, and a newer write adds a newer version.
 */
public final class Memtable {

    /** Rough per-entry cost of the skip-list node, key object and tag, on top of key and value bytes. */
    private static final int ENTRY_OVERHEAD = 64;

    /** Tombstones carry no value, but the skip list does not accept null. */
    private static final byte[] NO_VALUE = new byte[0];

    private final ConcurrentSkipListMap<InternalKey, byte[]> entries = new ConcurrentSkipListMap<>();
    private final AtomicLong approximateBytes = new AtomicLong();

    /** Adds one entry. Called by one writer at a time; sequences must not repeat. */
    public void add(long sequence, ValueType type, byte[] userKey, byte[] value) {
        byte[] stored = type == ValueType.DELETION ? NO_VALUE : value;
        entries.put(new InternalKey(userKey, sequence, type), stored);
        approximateBytes.addAndGet(userKey.length + stored.length + ENTRY_OVERHEAD);
    }

    /** The newest version of {@code userKey} with sequence at most {@code snapshot}. */
    public Lookup get(byte[] userKey, long snapshot) {
        Map.Entry<InternalKey, byte[]> entry = entries.ceilingEntry(InternalKey.seekKey(userKey, snapshot));
        if (entry == null || !Arrays.equals(entry.getKey().userKey(), userKey)) {
            return Lookup.ABSENT;
        }
        return entry.getKey().type() == ValueType.DELETION ? Lookup.DELETED : Lookup.found(entry.getValue());
    }

    /** Every entry, every version, in internal-key order. */
    public Iterator<Map.Entry<InternalKey, byte[]>> iterator() {
        return entries.entrySet().iterator();
    }

    /** Entries from {@code from} onwards, in internal-key order. */
    public ConcurrentNavigableMap<InternalKey, byte[]> tailFrom(InternalKey from) {
        return entries.tailMap(from, true);
    }

    public long approximateBytes() {
        return approximateBytes.get();
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Result of a lookup: found with a value, deleted by a tombstone, or not here at all. */
    public static final class Lookup {
        public static final Lookup ABSENT = new Lookup(State.ABSENT, null);
        public static final Lookup DELETED = new Lookup(State.DELETED, null);

        public enum State { FOUND, DELETED, ABSENT }

        private final State state;
        private final byte[] value;

        private Lookup(State state, byte[] value) {
            this.state = state;
            this.value = value;
        }

        static Lookup found(byte[] value) {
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
}
