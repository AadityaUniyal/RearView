package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.internal.VisibleIterator;
import java.io.Closeable;
import java.io.IOException;

/**
 * The live entries of a key range, in ascending key order, as one consistent view. Use it as
 * {@code while (cursor.next()) { cursor.key(); cursor.value(); }}.
 *
 * <p>Not thread-safe. The view does not change as other writes arrive. Close it when done: until then, the
 * table files it reads cannot be deleted.
 */
public final class Cursor implements Closeable {

    private final Sediment owner;
    private final VisibleIterator entries;
    private final byte[] from;
    private final byte[] to;
    private final Runnable release;
    private boolean started;
    private boolean positioned;
    private boolean closed;

    Cursor(Sediment owner, VisibleIterator entries, byte[] from, byte[] to, Runnable release) {
        this.owner = owner;
        this.entries = entries;
        this.from = from;
        this.to = to;
        this.release = release;
    }

    /** Moves to the next entry, the first one on the first call. Returns {@code false} once the range is done. */
    public boolean next() throws IOException {
        if (closed) {
            throw new IllegalStateException("cursor is closed");
        }
        owner.checkOpen();
        if (!started) {
            started = true;
            if (from == null) {
                entries.seekToFirst();
            } else {
                entries.seek(from);
            }
        } else if (positioned) {
            entries.next();
        } else {
            return false;
        }
        positioned = entries.valid() && (to == null || Bytes.compare(entries.key(), to) < 0);
        return positioned;
    }

    public byte[] key() {
        checkPositioned();
        return entries.key().clone();
    }

    public byte[] value() {
        checkPositioned();
        return entries.value().clone();
    }

    /** Releases the files the cursor reads, which compaction may then delete. */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            release.run();
        }
    }

    private void checkPositioned() {
        if (closed || !positioned) {
            throw new IllegalStateException("cursor is not at an entry");
        }
    }
}
