package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import java.io.IOException;

/**
 * Reads records written by {@link LogWriter}, in order, and stops at the first record that is incomplete or
 * fails its checksum.
 *
 * <p>A crash can leave the last record half-written, so a bad record is treated as the end of the log, not as an
 * error. Everything from it to the end of the file is counted in {@link #droppedBytes()}, with the reason in
 * {@link #stopReason()}, so recovery can report what it ignored. Only records that were never acknowledged as
 * durable can be lost this way; whether a bad record in the middle of a log means disk damage is for the caller
 * to judge from these numbers.
 */
public final class LogReader {

    private final ReadableFile file;
    private final long size;
    private long position;
    private String stopReason;

    public LogReader(ReadableFile file) throws IOException {
        this.file = file;
        this.size = file.size();
    }

    /** The next record's payload, or {@code null} at the end of the log or at the first bad record. */
    public byte[] next() throws IOException {
        if (stopReason != null || position == size) {
            return null;
        }
        if (size - position < LogFormat.HEADER_SIZE) {
            return stop("incomplete header");
        }
        byte[] header = file.read(position, LogFormat.HEADER_SIZE);
        int length = ((header[4] & 0xFF) << 24) | ((header[5] & 0xFF) << 16)
                | ((header[6] & 0xFF) << 8) | (header[7] & 0xFF);
        if (length < 0 || length > LogFormat.MAX_PAYLOAD) {
            return stop("impossible length " + length);
        }
        if (size - position - LogFormat.HEADER_SIZE < length) {
            return stop("incomplete payload");
        }
        if ((header[8] & 0xFF) != LogFormat.TYPE_FULL) {
            return stop("unknown record type " + (header[8] & 0xFF));
        }
        byte[] payload = file.read(position + LogFormat.HEADER_SIZE, length);
        int stored = ((header[0] & 0xFF) << 24) | ((header[1] & 0xFF) << 16)
                | ((header[2] & 0xFF) << 8) | (header[3] & 0xFF);
        if (stored != LogFormat.checksum(header, payload, 0, length)) {
            return stop("checksum mismatch");
        }
        position += LogFormat.HEADER_SIZE + length;
        return payload;
    }

    /** Bytes of whole, valid records read so far. */
    public long validBytes() {
        return position;
    }

    /** Bytes after the last valid record that were ignored. Zero when the log ended cleanly. */
    public long droppedBytes() {
        return stopReason == null ? 0 : size - position;
    }

    /** Why reading stopped early, or {@code null} if it has not. */
    public String stopReason() {
        return stopReason;
    }

    private byte[] stop(String reason) {
        stopReason = reason + " at offset " + position;
        return null;
    }
}
