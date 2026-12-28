package io.github.aadityauniyal.rearview.record;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.poll.SnapshotListener;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32C;
import java.util.zip.GZIPOutputStream;

/**
 * Saves every snapshot exactly as fetched, so a day of real traffic can be replayed into the store and the
 * benchmarks.
 *
 * <p>Snapshots go to {@code <root>/<feed id>/<yyyy-MM-dd>/<HH>.rvr}, one file per UTC hour. Each snapshot is one
 * frame: {@code [magic "RVR1"][length: u32][crc32c of the payload: u32][payload]}, where the payload is a gzip
 * member holding {@code [fetched at, ms: u64][length: u32][bytes]}. The frame, not gzip, marks where a snapshot
 * ends: gzip readers skip junk after a member without a word, and a torn gzip trailer looks like a clean end,
 * so neither could tell a damaged tail from a whole file. A crash in the middle of a write damages only the
 * last frame, and {@link RecordingReader} stops there and counts it. Writes are not fsynced: losing the last few seconds of a recording in a
 * power cut costs little, and syncing every few seconds for every feed would cost more.
 *
 * <p>Failed fetches are not recorded. The bytes are kept even when they do not parse, which is what debugging a
 * publisher's feed needs.
 */
public final class SnapshotRecorder implements SnapshotListener {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH").withZone(ZoneOffset.UTC);
    static final String SUFFIX = ".rvr";
    static final int MAGIC = 0x52565231;

    private final Path root;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public SnapshotRecorder(Path root) {
        this.root = root;
    }

    /** The directory one feed's recordings go to. */
    public Path feedDirectory(String feedId) {
        return root.resolve(feedId);
    }

    @Override
    public void onSnapshot(Feed feed, Instant fetchedAt, byte[] bytes) {
        try {
            record(feed.id(), fetchedAt, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("recording " + feed.id() + " failed", e);
        }
    }

    @Override
    public void onFailure(Feed feed, Instant failedAt, Exception error) {
        // Only snapshots are recorded.
    }

    void record(String feedId, Instant fetchedAt, byte[] bytes) throws IOException {
        byte[] member = frame(member(fetchedAt, bytes));
        Path file = feedDirectory(feedId).resolve(DAY.format(fetchedAt)).resolve(HOUR.format(fetchedAt) + SUFFIX);
        synchronized (locks.computeIfAbsent(feedId, k -> new Object())) {
            Files.createDirectories(file.getParent());
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND)) {
                ByteBuffer buffer = ByteBuffer.wrap(member);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
            }
        }
    }

    private static byte[] frame(byte[] payload) {
        CRC32C crc = new CRC32C();
        crc.update(payload);
        ByteBuffer frame = ByteBuffer.allocate(12 + payload.length);
        frame.putInt(MAGIC).putInt(payload.length).putInt((int) crc.getValue()).put(payload);
        return frame.array();
    }

    private static byte[] member(Instant fetchedAt, byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length / 4 + 64);
        try (DataOutputStream data = new DataOutputStream(new GZIPOutputStream(out))) {
            data.writeLong(fetchedAt.toEpochMilli());
            data.writeInt(bytes.length);
            data.write(bytes);
        }
        return out.toByteArray();
    }
}
