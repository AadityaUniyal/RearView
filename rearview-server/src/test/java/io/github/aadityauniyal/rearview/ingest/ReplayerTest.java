package io.github.aadityauniyal.rearview.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.record.RecordedSnapshot;
import io.github.aadityauniyal.rearview.record.RecordingReader;
import io.github.aadityauniyal.rearview.record.SnapshotRecorder;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayerTest {

    private static final long DAY = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"));

    @TempDir
    Path dir;

    /** A clock that only moves when the replayer sleeps, and a log of how long each sleep was. */
    private static final class FakeTime {
        long now = 1_000_000_000L;
        final List<Long> sleeps = new ArrayList<>();

        void sleep(long nanos) {
            sleeps.add(nanos);
            now += nanos;
        }
    }

    private static RecordedSnapshot at(long seconds, FeedSimulator sim) {
        return new RecordedSnapshot(Instant.ofEpochSecond(seconds), sim.snapshotAt(seconds));
    }

    private static FeedSimulator sim() {
        return new FeedSimulator(SyntheticCity.generate(2, 28.61, 77.21, 2, 8, 10, 6, 9),
                SimulationOptions.messy(2, DAY));
    }

    @Test
    void keepsTheRecordedRhythmScaledBySpeed() throws IOException {
        FakeTime time = new FakeTime();
        FeedSimulator sim = sim();
        Replayer replayer = new Replayer(new Ingester(new MemoryPingStore(), 1), 10, () -> time.now, time::sleep);
        long t = DAY + 7 * 3600;
        for (long offset : new long[] {0, 10, 20, 50}) {
            replayer.accept(at(t + offset, sim));
        }
        // 10, 10 and 30 recorded seconds at ten times speed.
        assertEquals(List.of(1_000_000_000L, 1_000_000_000L, 3_000_000_000L), time.sleeps);
        assertEquals(4, replayer.stats().snapshots());
    }

    @Test
    void ingestTimeIsTakenOffTheNextWaitSoNothingDrifts() throws IOException {
        FakeTime time = new FakeTime();
        FeedSimulator sim = sim();
        Replayer replayer = new Replayer(new Ingester(new MemoryPingStore(), 1), 1, () -> time.now, time::sleep);
        long t = DAY + 7 * 3600;
        replayer.accept(at(t, sim));
        time.now += 4_000_000_000L;
        replayer.accept(at(t + 10, sim));
        time.now += 12_000_000_000L;
        replayer.accept(at(t + 20, sim));
        assertEquals(List.of(6_000_000_000L), time.sleeps);
    }

    @Test
    void speedZeroNeverWaits() throws IOException {
        FakeTime time = new FakeTime();
        FeedSimulator sim = sim();
        Replayer replayer = new Replayer(new Ingester(new MemoryPingStore(), 1), 0, () -> time.now, time::sleep);
        for (long t = DAY + 7 * 3600; t < DAY + 7 * 3600 + 600; t += 10) {
            replayer.accept(at(t, sim));
        }
        assertTrue(time.sleeps.isEmpty());
        assertEquals(60, replayer.stats().snapshots());
        assertTrue(replayer.stats().written() > 0);
    }

    @Test
    void aReplayedRecordingStoresWhatLiveIngestWould() throws IOException {
        FeedSimulator sim = sim();
        SnapshotRecorder recorder = new SnapshotRecorder(dir);
        MemoryPingStore live = new MemoryPingStore();
        Ingester liveIngest = new Ingester(live, 5);
        for (long t = DAY + 7 * 3600; t < DAY + 8 * 3600; t += 10) {
            RecordedSnapshot snapshot = at(t, sim);
            recorder.onSnapshot(FeedFor.TEST, snapshot.fetchedAt(), snapshot.bytes());
            liveIngest.ingest(snapshot.fetchedAt(), snapshot.bytes());
        }
        recorder.onSnapshot(FeedFor.TEST, Instant.ofEpochSecond(DAY + 8 * 3600), new byte[] {1, 2, 3});

        MemoryPingStore replayed = new MemoryPingStore();
        Replayer replayer = new Replayer(new Ingester(replayed, 5), 0);
        RecordingReader.readFeed(recorder.feedDirectory(FeedFor.TEST.id()), s -> {
            try {
                replayer.accept(s);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        Replayer.Stats stats = replayer.stats();
        assertEquals(361, stats.snapshots());
        assertEquals(1, stats.unparseable());
        for (int v = 1; v <= 40; v++) {
            String vehicle = String.format("SIM-%04d", v);
            List<Ping> a = live.vehicleTrack(5, vehicle, 0, Long.MAX_VALUE, 100_000);
            assertEquals(a, replayed.vehicleTrack(5, vehicle, 0, Long.MAX_VALUE, 100_000), vehicle);
        }
        assertTrue(stats.written() > 1000);
    }

    @Test
    void refusesNonsenseSpeeds() {
        Ingester ingester = new Ingester(new MemoryPingStore(), 1);
        assertThrows(IllegalArgumentException.class, () -> new Replayer(ingester, -1));
        assertThrows(IllegalArgumentException.class, () -> new Replayer(ingester, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new Replayer(ingester, Double.POSITIVE_INFINITY));
    }
}
