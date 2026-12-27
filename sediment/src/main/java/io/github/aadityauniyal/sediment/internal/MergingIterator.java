package io.github.aadityauniyal.sediment.internal;

import java.io.IOException;
import java.util.List;

/**
 * Merges several sorted iterators over encoded internal keys into one sorted sequence.
 *
 * <p>The smallest current key is found by a linear pass over the children. With a memtable, an immutable
 * memtable, a handful of level-0 tables and one iterator per deeper level, the children are few, so a heap would
 * not pay for itself.
 *
 * <p>Sequence numbers are unique, so two children are never at the same internal key. If they were, the earlier
 * child in the list would come first.
 */
public final class MergingIterator implements KvIterator {

    private final List<KvIterator> children;
    private KvIterator current;

    public MergingIterator(List<KvIterator> children) {
        this.children = List.copyOf(children);
    }

    @Override
    public boolean valid() {
        return current != null;
    }

    @Override
    public void seekToFirst() throws IOException {
        for (KvIterator child : children) {
            child.seekToFirst();
        }
        pickSmallest();
    }

    @Override
    public void seek(byte[] target) throws IOException {
        for (KvIterator child : children) {
            child.seek(target);
        }
        pickSmallest();
    }

    @Override
    public void next() throws IOException {
        if (current == null) {
            throw new IllegalStateException("iterator is not at an entry");
        }
        current.next();
        pickSmallest();
    }

    @Override
    public byte[] key() {
        return current.key();
    }

    @Override
    public byte[] value() {
        return current.value();
    }

    private void pickSmallest() {
        KvIterator smallest = null;
        for (KvIterator child : children) {
            if (child.valid() && (smallest == null
                    || InternalKey.compareEncoded(child.key(), smallest.key()) < 0)) {
                smallest = child;
            }
        }
        current = smallest;
    }
}
