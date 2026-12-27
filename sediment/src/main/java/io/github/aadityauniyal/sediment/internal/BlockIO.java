package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.EOFException;
import java.io.IOException;
import java.util.zip.CRC32C;

/**
 * Writes and reads blocks with a checksum trailer:
 *
 * <pre>
 * [contents][type u8][crc32c u32 of contents and type]
 * </pre>
 *
 * The type byte is always 0 ("uncompressed") for now; it leaves room for compression without a format change.
 * A block whose checksum does not match is reported as {@link CorruptionException} and its contents are never
 * returned.
 */
public final class BlockIO {

    public static final int TRAILER_SIZE = 5;
    private static final int TYPE_UNCOMPRESSED = 0;

    private BlockIO() {
    }

    public static BlockHandle write(WritableFile file, byte[] contents) throws IOException {
        BlockHandle handle = new BlockHandle(file.size(), contents.length);
        byte[] trailer = new byte[TRAILER_SIZE];
        trailer[0] = TYPE_UNCOMPRESSED;
        int crc = checksum(contents, TYPE_UNCOMPRESSED);
        trailer[1] = (byte) (crc >>> 24);
        trailer[2] = (byte) (crc >>> 16);
        trailer[3] = (byte) (crc >>> 8);
        trailer[4] = (byte) crc;
        file.append(contents);
        file.append(trailer);
        return handle;
    }

    public static byte[] read(ReadableFile file, BlockHandle handle) throws IOException {
        long end = handle.offset() + handle.size() + TRAILER_SIZE;
        if (handle.size() > Integer.MAX_VALUE - TRAILER_SIZE || end > file.size()) {
            throw new CorruptionException(handle + " runs past the end of the file");
        }
        byte[] raw = new byte[(int) handle.size() + TRAILER_SIZE];
        try {
            file.readFully(handle.offset(), raw, 0, raw.length);
        } catch (EOFException e) {
            throw new CorruptionException(handle + " runs past the end of the file");
        }
        int size = (int) handle.size();
        int type = raw[size] & 0xFF;
        if (type != TYPE_UNCOMPRESSED) {
            throw new CorruptionException(handle + " has unknown type " + type);
        }
        int stored = new ByteReader(raw, size + 1, 4).readFixed32();
        CRC32C crc = new CRC32C();
        crc.update(raw, 0, size + 1);
        if (stored != (int) crc.getValue()) {
            throw new CorruptionException(handle + " failed its checksum");
        }
        byte[] contents = new byte[size];
        System.arraycopy(raw, 0, contents, 0, size);
        return contents;
    }

    private static int checksum(byte[] contents, int type) {
        CRC32C crc = new CRC32C();
        crc.update(contents);
        crc.update(type);
        return (int) crc.getValue();
    }
}
