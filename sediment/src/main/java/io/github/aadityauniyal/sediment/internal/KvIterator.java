package io.github.aadityauniyal.sediment.internal;

import java.io.IOException;

/**
 * A position in a sorted sequence of entries. Blocks, tables, memtables and the merge of them all expose this
 * one shape, so they can be combined freely.
 *
 * <p>Movement methods may read from disk and so may throw; a damaged entry is reported as
 * {@link io.github.aadityauniyal.sediment.CorruptionException}.
 */
public interface KvIterator {

    /** Whether the iterator is at an entry. {@link #key()} and {@link #value()} are only meaningful if so. */
    boolean valid();

    void seekToFirst() throws IOException;

    /** Moves to the first entry whose key is at or after {@code target}. */
    void seek(byte[] target) throws IOException;

    void next() throws IOException;

    byte[] key();

    byte[] value();
}
