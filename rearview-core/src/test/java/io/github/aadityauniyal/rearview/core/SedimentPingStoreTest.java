package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SedimentPingStoreTest extends PingStoreContract {

    @TempDir
    Path dir;

    @Override
    protected PingStore open() throws IOException {
        // A small memtable, so the tests read across flushed tables and compactions, not only memory.
        return SedimentPingStore.open(dir, Options.defaults().withMemtableBytes(16 * 1024));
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

    private static List<Ping> batch(Random random, int index) {
        List<Ping> pings = new ArrayList<>();
        int size = 1 + random.nextInt(8);
        for (int i = 0; i < size; i++) {
            pings.add(ping(1, "v" + random.nextInt(20), index * 10_000L + i, new String[] {"R", "S", ""}[random.nextInt(3)]));
        }
        return pings;
    }

    private static int visible(PingStore store, List<Ping> batch) throws IOException {
        int found = 0;
        for (Ping ping : batch) {
            List<Ping> track = store.vehicleTrack(1, ping.vehicleId(), ping.timestampMillis(),
                    ping.timestampMillis() + 1, 1);
            List<Ping> route = store.routePings(1, ping.routeId(), ping.timestampMillis(),
                    ping.timestampMillis() + 1, 100);
            boolean inTrack = track.equals(List.of(ping));
            boolean inRoute = route.contains(ping);
            assertEquals(inTrack, inRoute, "the vehicle entry and the route index disagree for " + ping);
            found += inTrack ? 1 : 0;
        }
        return found;
    }

    @Test
    void aCrashKeepsEveryAcknowledgedSnapshotAndNoPartOfAnother() throws IOException {
        int crashesInsideWrites = 0;
        for (int seed = 0; seed < 40; seed++) {
            Random random = new Random(seed);
            SimStorage disk = new SimStorage(seed);
            List<List<Ping>> acknowledged = new ArrayList<>();
            List<Ping> inFlight = null;
            PingStore store = new SedimentPingStore(Sediment.open(disk, crashOptions()));
            disk.crashAfter(20 + random.nextInt(400));
            try {
                for (int i = 0; i < 500; i++) {
                    inFlight = batch(random, i);
                    store.write(inFlight);
                    acknowledged.add(inFlight);
                    inFlight = null;
                }
            } catch (IOException e) {
                assertTrue(powerCut(e), "unexpected failure: " + e);
                crashesInsideWrites++;
            }
            disk.disarm();
            disk.crash();
            try (PingStore reopened = new SedimentPingStore(Sediment.open(disk, crashOptions()))) {
                for (List<Ping> done : acknowledged) {
                    assertEquals(done.size(), visible(reopened, done), "seed " + seed);
                }
                if (inFlight != null) {
                    int seen = visible(reopened, inFlight);
                    assertTrue(seen == 0 || seen == inFlight.size(),
                            "seed " + seed + ": " + seen + " of " + inFlight.size() + " pings of a torn snapshot");
                }
            }
        }
        assertTrue(crashesInsideWrites > 20, "crashes inside writes: " + crashesInsideWrites);
    }
}
