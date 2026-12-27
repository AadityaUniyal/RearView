package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.Closeable;
import java.io.IOException;

/** Appends framed, checksummed records to a write-ahead log file. Not thread-safe. */
public final class LogWriter implements Closeable {

    private final WritableFile file;

    public LogWriter(WritableFile file) {
        this.file = file;
    }

    /**
     * Appends one record. Header and payload go out in a single append, so a crash tears at most this record,
     * never an earlier one. The record is durable only after {@link #sync()}.
     */
    public void add(byte[] payload) throws IOException {
        add(payload, 0, payload.length);
    }

    public void add(byte[] payload, int offset, int length) throws IOException {
        if (length > LogFormat.MAX_PAYLOAD) {
            throw new IllegalArgumentException("record of " + length + " bytes exceeds " + LogFormat.MAX_PAYLOAD);
        }
        byte[] record = new byte[LogFormat.HEADER_SIZE + length];
        record[4] = (byte) (length >>> 24);
        record[5] = (byte) (length >>> 16);
        record[6] = (byte) (length >>> 8);
        record[7] = (byte) length;
        record[8] = (byte) LogFormat.TYPE_FULL;
        System.arraycopy(payload, offset, record, LogFormat.HEADER_SIZE, length);
        int crc = LogFormat.checksum(record, record, LogFormat.HEADER_SIZE, length);
        record[0] = (byte) (crc >>> 24);
        record[1] = (byte) (crc >>> 16);
        record[2] = (byte) (crc >>> 8);
        record[3] = (byte) crc;
        file.append(record);
    }

    public void sync() throws IOException {
        file.sync();
    }

    /** Bytes written to the log so far. */
    public long size() {
        return file.size();
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
