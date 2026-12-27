package io.github.aadityauniyal.sediment.storage;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;

/** A file read at explicit positions, so one handle can serve many readers. */
public interface ReadableFile extends Closeable {

    long size() throws IOException;

    /**
     * Reads exactly {@code length} bytes starting at {@code position}.
     *
     * @throws EOFException if the file ends first
     */
    void readFully(long position, byte[] destination, int offset, int length) throws IOException;

    default byte[] read(long position, int length) throws IOException {
        byte[] bytes = new byte[length];
        readFully(position, bytes, 0, length);
        return bytes;
    }
}
