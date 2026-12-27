package io.github.aadityauniyal.sediment.internal;

import java.util.zip.CRC32C;

/**
 * Layout of a write-ahead log record:
 *
 * <pre>
 * [crc32c u32][length u32][type u8][payload: length bytes]
 * </pre>
 *
 * The checksum covers length, type and payload, so a damaged length is caught too. Records follow each other
 * with no padding.
 */
public final class LogFormat {

    public static final int HEADER_SIZE = 9;

    /** The only record type so far: one whole payload. */
    public static final int TYPE_FULL = 1;

    /**
     * Largest payload accepted. A torn or damaged length field is then rejected outright instead of being
     * trusted for a huge read.
     */
    public static final int MAX_PAYLOAD = 64 * 1024 * 1024;

    private LogFormat() {
    }

    /** Checksum of the length and type bytes (header bytes 4 to 8) followed by the payload. */
    static int checksum(byte[] header, byte[] payload, int payloadOffset, int payloadLength) {
        CRC32C crc = new CRC32C();
        crc.update(header, 4, 5);
        crc.update(payload, payloadOffset, payloadLength);
        return (int) crc.getValue();
    }
}
