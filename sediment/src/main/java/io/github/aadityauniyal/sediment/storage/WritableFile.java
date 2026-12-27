package io.github.aadityauniyal.sediment.storage;

import java.io.Closeable;
import java.io.IOException;

/** A file that only grows: bytes are appended at the end. */
public interface WritableFile extends Closeable {

    void append(byte[] data, int offset, int length) throws IOException;

    default void append(byte[] data) throws IOException {
        append(data, 0, data.length);
    }

    /** Makes every byte appended so far durable. */
    void sync() throws IOException;

    /** Bytes appended so far, synced or not. */
    long size();
}
