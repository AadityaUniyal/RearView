package io.github.aadityauniyal.sediment.internal;

import java.io.IOException;

/**
 * Turns a merged iterator over internal keys into the view a reader at one snapshot has: one entry per user key,
 * holding its newest value with sequence at most the snapshot, and no entry for keys whose newest visible
 * version is a tombstone. Keys are user keys.
 */
public final class VisibleIterator implements KvIterator {

    private final KvIterator internal;
    private final long snapshot;
    private byte[] key;
    private byte[] value;

    public VisibleIterator(KvIterator internal, long snapshot) {
        this.internal = internal;
        this.snapshot = snapshot;
    }

    @Override
    public boolean valid() {
        return key != null;
    }

    @Override
    public void seekToFirst() throws IOException {
        internal.seekToFirst();
        findVisible();
    }

    /** Moves to the first visible user key at or after {@code userKey}. */
    @Override
    public void seek(byte[] userKey) throws IOException {
        internal.seek(InternalKey.seekKey(userKey, snapshot).encode());
        findVisible();
    }

    @Override
    public void next() throws IOException {
        if (key == null) {
            throw new IllegalStateException("iterator is not at an entry");
        }
        skipRestOf(key);
        findVisible();
    }

    @Override
    public byte[] key() {
        return key;
    }

    @Override
    public byte[] value() {
        return value;
    }

    /**
     * From the current internal position, finds the next user key whose newest version at the snapshot is a value.
     * Versions newer than the snapshot are passed over; a tombstone hides every older version of its key.
     */
    private void findVisible() throws IOException {
        while (internal.valid()) {
            byte[] encoded = internal.key();
            if (InternalKey.sequenceOf(encoded) > snapshot) {
                internal.next();
                continue;
            }
            byte[] userKey = InternalKey.userKeyOf(encoded);
            if (InternalKey.typeOf(encoded) == ValueType.VALUE) {
                key = userKey;
                value = internal.value();
                return;
            }
            skipRestOf(userKey);
        }
        key = null;
        value = null;
    }

    private void skipRestOf(byte[] userKey) throws IOException {
        while (internal.valid() && InternalKey.hasUserKey(internal.key(), userKey)) {
            internal.next();
        }
    }
}
