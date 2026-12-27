package io.github.aadityauniyal.sediment.internal;

import java.io.IOException;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentNavigableMap;

/** Walks a memtable's skip list as a {@link KvIterator}, encoding each internal key as it is reached. */
final class MemtableIterator implements KvIterator {

    private final ConcurrentNavigableMap<InternalKey, byte[]> entries;
    private Iterator<Map.Entry<InternalKey, byte[]>> cursor;
    private byte[] key;
    private byte[] value;

    MemtableIterator(ConcurrentNavigableMap<InternalKey, byte[]> entries) {
        this.entries = entries;
    }

    @Override
    public boolean valid() {
        return key != null;
    }

    @Override
    public void seekToFirst() {
        cursor = entries.entrySet().iterator();
        advance();
    }

    @Override
    public void seek(byte[] target) throws IOException {
        cursor = entries.tailMap(InternalKey.decode(target), true).entrySet().iterator();
        advance();
    }

    @Override
    public void next() {
        if (!valid()) {
            throw new IllegalStateException("iterator is not at an entry");
        }
        advance();
    }

    @Override
    public byte[] key() {
        return key;
    }

    @Override
    public byte[] value() {
        return value;
    }

    private void advance() {
        if (cursor.hasNext()) {
            Map.Entry<InternalKey, byte[]> entry = cursor.next();
            key = entry.getKey().encode();
            value = entry.getValue();
        } else {
            key = null;
            value = null;
        }
    }
}
