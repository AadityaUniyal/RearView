package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import org.opentest4j.AssertionFailedError;
import org.junit.jupiter.api.Test;

/**
 * Plants known bugs and checks that the tests catch them. A test that passes with the bug in place proves
 * nothing, so each control must make its test fail.
 */
class NegativeControlTest {

    @Test
    void crashTestCatchesMissingFsync() throws IOException {
        int caught = 0;
        String example = null;
        for (long seed = 0; seed < CrashTest.SEEDS; seed++) {
            SimStorage disk = new SimStorage(seed);
            String failure = CrashTest.checkEveryBatchMode(new NoSyncStorage(disk), disk, new Workload(seed));
            if (failure != null) {
                caught++;
                example = example == null ? failure : example;
            }
        }
        // Some seeds may never crash after an unsynced write, but most must expose the bug.
        assertTrue(caught > CrashTest.SEEDS / 2, "missing fsync caught in only " + caught + " of "
                + CrashTest.SEEDS + " seeds; first: " + example);
    }

    @Test
    void modelTestCatchesTombstonesDroppedTooEarly() throws IOException {
        int caught = 0;
        String example = null;
        for (long seed = 0; seed < 50; seed++) {
            try {
                ModelTest.run(new Workload(seed), new SimStorage(seed), 300, Options::withTombstonesDroppedEarlyForTesting);
            } catch (AssertionFailedError e) {
                caught++;
                example = example == null ? e.getMessage() : example;
            }
        }
        // A deleted value only comes back if an older version sits in a deeper level when its tombstone is dropped.
        assertTrue(caught > 10, "early tombstone drops caught in only " + caught + " of 50 seeds");
        System.out.println("Example of a caught early tombstone drop: " + example);
    }

    @Test
    void sameWorkloadPassesWithRealSyncs() throws IOException {
        // The control is only meaningful if the only difference is the planted bug.
        for (long seed = 0; seed < 20; seed++) {
            SimStorage disk = new SimStorage(seed);
            String failure = CrashTest.checkEveryBatchMode(disk, disk, new Workload(seed));
            assertTrue(failure == null, failure);
        }
    }
}
