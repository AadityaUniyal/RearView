package io.github.aadityauniyal.sediment;

import java.io.Closeable;

/**
 * A fixed point in the database's history. Reads through a snapshot see exactly the writes made before it was
 * taken, however many writes, flushes and (later) compactions happen after.
 *
 * <p>Close a snapshot when done with it: while it is open, the database must keep every version it can see.
 */
public final class Snapshot implements Closeable {

    final Sediment owner;
    final long sequence;
    private volatile boolean released;

    Snapshot(Sediment owner, long sequence) {
        this.owner = owner;
        this.sequence = sequence;
    }

    boolean isReleased() {
        return released;
    }

    @Override
    public void close() {
        if (!released) {
            released = true;
            owner.release(this);
        }
    }
}
