package io.github.aadityauniyal.rearview.record;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.CRC32C;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/** Reads back what {@link SnapshotRecorder} wrote, in time order, stopping cleanly at a damaged tail. */
public final class RecordingReader {

    /** Larger lengths mean the file is damaged; no real snapshot comes near this. */
    static final int MAX_SNAPSHOT_BYTES = 64 << 20;

    /**
     * @param snapshots snapshots read
     * @param damaged   files whose tail could not be read, usually from a crash during a write
     */
    public record Result(long snapshots, int damaged) {
    }

    private RecordingReader() {
    }

    /** Every recording file of one feed, oldest first. */
    public static List<Path> files(Path feedDirectory) throws IOException {
        if (!Files.isDirectory(feedDirectory)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(feedDirectory, 2)) {
            walk.filter(p -> p.getFileName().toString().endsWith(SnapshotRecorder.SUFFIX)).forEach(files::add);
        }
        // Day directories and hour files are named so that text order is time order.
        files.sort((a, b) -> feedDirectory.relativize(a).toString().replace('\\', '/')
                .compareTo(feedDirectory.relativize(b).toString().replace('\\', '/')));
        return files;
    }

    /** Reads every snapshot of one feed, oldest first. */
    public static Result readFeed(Path feedDirectory, Consumer<RecordedSnapshot> into) throws IOException {
        long snapshots = 0;
        int damaged = 0;
        for (Path file : files(feedDirectory)) {
            Result result = readFile(file, into);
            snapshots += result.snapshots();
            damaged += result.damaged();
        }
        return new Result(snapshots, damaged);
    }

    /**
     * Reads one file. The file ends cleanly only at a frame boundary; a short frame, a wrong magic number, a
     * checksum mismatch or a payload that does not decompress ends it as damaged, without throwing.
     */
    public static Result readFile(Path file, Consumer<RecordedSnapshot> into) throws IOException {
        long count = 0;
        long consumed = 0;
        long size = Files.size(file);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            while (true) {
                int magic;
                try {
                    magic = in.readInt();
                } catch (EOFException e) {
                    // Clean only if the file ended exactly where the last whole frame did.
                    return new Result(count, size > consumed ? 1 : 0);
                }
                if (magic != SnapshotRecorder.MAGIC) {
                    return new Result(count, 1);
                }
                int length = in.readInt();
                int expected = in.readInt();
                if (length < 0 || length > MAX_SNAPSHOT_BYTES) {
                    return new Result(count, 1);
                }
                byte[] payload = new byte[length];
                in.readFully(payload);
                CRC32C crc = new CRC32C();
                crc.update(payload);
                if ((int) crc.getValue() != expected) {
                    return new Result(count, 1);
                }
                into.accept(decode(payload));
                count++;
                consumed += 12 + length;
            }
        } catch (EOFException | ZipException e) {
            return new Result(count, 1);
        }
    }

    private static RecordedSnapshot decode(byte[] payload) throws IOException {
        try (DataInputStream data = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(payload)))) {
            long millis = data.readLong();
            int length = data.readInt();
            if (length < 0 || length > MAX_SNAPSHOT_BYTES) {
                throw new ZipException("bad snapshot length");
            }
            byte[] bytes = new byte[length];
            data.readFully(bytes);
            return new RecordedSnapshot(Instant.ofEpochMilli(millis), bytes);
        }
    }
}
