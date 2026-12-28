package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SedimentReliabilityStoreTest extends ReliabilityStoreContract {

    @TempDir
    Path dir;

    private Sediment engine;

    @Override
    protected ReliabilityStore open() throws IOException {
        if (engine != null) {
            engine.close();
        }
        // A small memtable, so reads and the hour rewrites cross flushed tables, not only memory.
        engine = Sediment.open(dir, Options.defaults().withMemtableBytes(8 * 1024));
        return new SedimentReliabilityStore(engine);
    }

    @AfterEach
    void closeEngine() throws IOException {
        if (engine != null) {
            engine.close();
        }
    }

    private static Options crashOptions() {
        return Options.defaults().withMemtableBytes(4 * 1024).withBackgroundWork(false)
                .withLevelZeroCompactionTrigger(2).withTargetFileBytes(4096).withLevelOneBytes(8192);
    }

    private static boolean powerCut(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SimStorage.PowerCut) {
                return true;
            }
        }
        return false;
    }

    private record Hour(long start, List<StopArrival> arrivals, List<HourlySummary> summaries) {
    }

    /** The reference store after these hours were finished in order. */
    private static MemoryReliabilityStore replay(List<Hour> hours) throws IOException {
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        for (Hour hour : hours) {
            store.finishHour(1, hour.start(), hour.arrivals(), hour.summaries());
        }
        return store;
    }

    @Test
    void aCrashWhileRewritingAnHourLeavesTheOldHourOrTheNewOne() throws IOException {
        int crashesInsideWrites = 0;
        for (int seed = 0; seed < 40; seed++) {
            Random random = new Random(seed);
            SimStorage disk = new SimStorage(seed);
            List<Hour> acknowledged = new ArrayList<>();
            Hour inFlight = null;
            ReliabilityStore store = new SedimentReliabilityStore(Sediment.open(disk, crashOptions()));
            disk.crashAfter(20 + random.nextInt(400));
            try {
                for (int i = 0; i < 400; i++) {
                    long start = random.nextInt(6) * H;
                    inFlight = new Hour(start, randomArrivals(random, start), randomSummaries(random, start));
                    store.finishHour(1, start, inFlight.arrivals(), inFlight.summaries());
                    acknowledged.add(inFlight);
                    inFlight = null;
                }
            } catch (IOException e) {
                assertTrue(powerCut(e), "unexpected failure: " + e);
                crashesInsideWrites++;
            }
            disk.disarm();
            disk.crash();
            try (Sediment reopened = Sediment.open(disk, crashOptions())) {
                List<Object> found = state(new SedimentReliabilityStore(reopened));
                boolean old = found.equals(state(replay(acknowledged)));
                List<Hour> withInFlight = new ArrayList<>(acknowledged);
                if (inFlight != null) {
                    withInFlight.add(inFlight);
                }
                boolean next = inFlight != null && found.equals(state(replay(withInFlight)));
                assertTrue(old || next, "seed " + seed + ": neither the old hour nor the new one");
            }
        }
        assertTrue(crashesInsideWrites > 20, "crashes inside writes: " + crashesInsideWrites);
    }
}
