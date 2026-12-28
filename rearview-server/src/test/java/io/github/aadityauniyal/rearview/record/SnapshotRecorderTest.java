package io.github.aadityauniyal.rearview.record;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnapshotRecorderTest {

    @TempDir
    Path root;

    private static byte[] bytes(int n, int fill) {
        byte[] b = new byte[n];
        Arrays.fill(b, (byte) fill);
        return b;
    }

    private static List<RecordedSnapshot> readAll(Path dir) throws IOException {
        List<RecordedSnapshot> out = new ArrayList<>();
        RecordingReader.readFeed(dir, out::add);
        return out;
    }

    @Test
    void writesOneFilePerHourAndReadsBackInOrder() throws IOException {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        Instant t = Instant.parse("2026-03-02T23:59:50Z");
        recorder.record("city", t, bytes(100, 1));
        recorder.record("city", t.plusSeconds(10), bytes(200, 2));
        recorder.record("city", t.plusSeconds(20), bytes(0, 0));
        recorder.record("city", Instant.parse("2026-03-02T09:00:00Z"), bytes(5, 9));

        List<Path> files = RecordingReader.files(recorder.feedDirectory("city"));
        assertEquals(List.of("2026-03-02/09.rvr", "2026-03-02/23.rvr", "2026-03-03/00.rvr"),
                files.stream().map(p -> root.resolve("city").relativize(p).toString().replace('\\', '/')).toList());

        List<RecordedSnapshot> read = readAll(recorder.feedDirectory("city"));
        assertEquals(4, read.size());
        assertEquals(Instant.parse("2026-03-02T09:00:00Z"), read.get(0).fetchedAt());
        assertEquals(t, read.get(1).fetchedAt());
        assertArrayEquals(bytes(200, 2), read.get(2).bytes());
        assertEquals(0, read.get(3).bytes().length);
    }

    @Test
    void keepsFeedsApart() throws IOException {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        Instant t = Instant.parse("2026-03-02T08:00:00Z");
        recorder.record("a", t, bytes(3, 1));
        recorder.record("b", t, bytes(4, 2));
        assertEquals(1, readAll(recorder.feedDirectory("a")).size());
        assertEquals(4, readAll(recorder.feedDirectory("b")).get(0).bytes().length);
        assertTrue(readAll(recorder.feedDirectory("none")).isEmpty());
    }

    @Test
    void aTornTailLosesOnlyTheLastSnapshot() throws IOException {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        Instant t = Instant.parse("2026-03-02T08:00:00Z");
        for (int i = 0; i < 5; i++) {
            recorder.record("city", t.plusSeconds(i), bytes(1000, i));
        }
        Path file = RecordingReader.files(recorder.feedDirectory("city")).get(0);
        byte[] whole = Files.readAllBytes(file);
        for (int cut = 1; cut < 40; cut += 3) {
            Files.write(file, Arrays.copyOf(whole, whole.length - cut));
            List<RecordedSnapshot> read = new ArrayList<>();
            RecordingReader.Result result = RecordingReader.readFile(file, read::add);
            assertEquals(4, read.size(), "cut " + cut);
            assertEquals(1, result.damaged());
            assertArrayEquals(bytes(1000, 3), read.get(3).bytes());
        }
        // A crash after only part of a frame's header was written.
        Files.write(file, Arrays.copyOf(whole, whole.length + 2));
        assertEquals(new RecordingReader.Result(5, 1), RecordingReader.readFile(file, s -> { }));
        Files.write(file, whole);
        assertEquals(new RecordingReader.Result(5, 0), RecordingReader.readFile(file, s -> { }));
        Files.write(file, new byte[0]);
        assertEquals(new RecordingReader.Result(0, 0), RecordingReader.readFile(file, s -> { }));
    }

    @Test
    void garbageAfterGoodSnapshotsIsDamageNotAnError() throws IOException {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        recorder.record("city", Instant.parse("2026-03-02T08:00:00Z"), bytes(10, 1));
        Path file = RecordingReader.files(recorder.feedDirectory("city")).get(0);
        Files.write(file, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12}, java.nio.file.StandardOpenOption.APPEND);
        RecordingReader.Result result = RecordingReader.readFile(file, s -> { });
        assertEquals(1, result.snapshots());
        assertEquals(1, result.damaged());
    }

    @Test
    void aFlippedBitIsCaughtByTheChecksum() throws IOException {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        Instant t = Instant.parse("2026-03-02T08:00:00Z");
        for (int i = 0; i < 3; i++) {
            recorder.record("city", t.plusSeconds(i), bytes(500, i));
        }
        Path file = RecordingReader.files(recorder.feedDirectory("city")).get(0);
        byte[] whole = Files.readAllBytes(file);
        whole[whole.length - 20] ^= 0x10;
        Files.write(file, whole);
        List<RecordedSnapshot> read = new ArrayList<>();
        assertEquals(new RecordingReader.Result(2, 1), RecordingReader.readFile(file, read::add));
    }

    @Test
    void concurrentWritersNeverInterleave() throws Exception {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        Instant t = Instant.parse("2026-03-02T08:00:00Z");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                int writer = w;
                jobs.add(pool.submit(() -> {
                    for (int i = 0; i < 50; i++) {
                        recorder.record(writer % 2 == 0 ? "a" : "b", t.plusMillis(i), bytes(3000, writer));
                    }
                    return null;
                }));
            }
            for (Future<?> job : jobs) {
                job.get();
            }
        } finally {
            pool.shutdownNow();
        }
        for (String feed : List.of("a", "b")) {
            List<RecordedSnapshot> read = readAll(recorder.feedDirectory(feed));
            assertEquals(100, read.size());
            for (RecordedSnapshot snapshot : read) {
                byte first = snapshot.bytes()[0];
                for (byte b : snapshot.bytes()) {
                    assertEquals(first, b);
                }
            }
        }
    }
}
