package io.github.aadityauniyal.sediment;

import static io.github.aadityauniyal.sediment.SedimentTest.b;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class SyncModeTest {

    private static final Options NO_SYNC = Options.defaults().withSyncMode(SyncMode.NONE);

    @Test
    void defaultIsEveryBatch() {
        assertEquals(SyncMode.EVERY_BATCH, Options.defaults().syncMode());
        assertEquals(SyncMode.NONE, NO_SYNC.syncMode());
        assertThrows(NullPointerException.class, () -> Options.defaults().withSyncMode(null));
    }

    @Test
    void noneModeDoesNotSyncOnWrite() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (Sediment db = Sediment.open(storage, NO_SYNC)) {
            long before = storage.syncCalls();
            for (int i = 0; i < 10; i++) {
                db.put(b("k" + i), b("v"));
            }
            assertEquals(before, storage.syncCalls());
        }
    }

    @Test
    void explicitSyncMakesNoneModeWritesDurable() throws IOException {
        for (long seed = 0; seed < 50; seed++) {
            SimStorage storage = new SimStorage(seed);
            Sediment db = Sediment.open(storage, NO_SYNC);
            db.put(b("a"), b("1"));
            db.put(b("b"), b("2"));
            db.sync();

            storage.crash();

            try (Sediment reopened = Sediment.open(storage, NO_SYNC)) {
                assertArrayEquals(b("1"), reopened.get(b("a")), "seed " + seed);
                assertArrayEquals(b("2"), reopened.get(b("b")), "seed " + seed);
            }
        }
    }

    @Test
    void closeSyncsInNoneMode() throws IOException {
        SimStorage storage = new SimStorage(9);
        try (Sediment db = Sediment.open(storage, NO_SYNC)) {
            db.put(b("a"), b("1"));
        }
        storage.crash();
        try (Sediment db = Sediment.open(storage, NO_SYNC)) {
            assertArrayEquals(b("1"), db.get(b("a")));
        }
    }

    @Test
    void unsyncedNoneModeWritesCanBeLost() throws IOException {
        boolean lostSome = false;
        for (long seed = 0; seed < 50 && !lostSome; seed++) {
            SimStorage storage = new SimStorage(seed);
            Sediment db = Sediment.open(storage, NO_SYNC);
            db.put(b("a"), b("1"));
            storage.crash();
            try (Sediment reopened = Sediment.open(storage, NO_SYNC)) {
                lostSome = reopened.get(b("a")) == null;
            }
        }
        // Confirms the simulation exercises the weaker guarantee rather than syncing behind our back.
        assertTrue(lostSome);
    }

    @Test
    void syncAfterCloseIsRejected() throws IOException {
        Sediment db = Sediment.open(new SimStorage(1), NO_SYNC);
        db.close();
        assertThrows(IllegalStateException.class, db::sync);
    }
}
