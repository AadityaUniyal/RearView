package io.github.aadityauniyal.sediment;

import static io.github.aadityauniyal.sediment.SedimentTest.b;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.LogWriter;
import io.github.aadityauniyal.sediment.storage.DiskStorage;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LockTest {

    @TempDir
    Path dir;

    @Test
    void aSecondOpenOnDiskIsRefusedUntilTheFirstCloses() throws IOException {
        Path path = dir.resolve("db");
        Sediment first = Sediment.open(path, Options.defaults());
        first.put(b("k"), b("v"));

        IOException refused = assertThrows(IOException.class, () -> Sediment.open(path, Options.defaults()));
        assertTrue(refused.getMessage().contains("already open"), refused.getMessage());

        first.close();
        try (Sediment second = Sediment.open(path, Options.defaults())) {
            assertArrayEquals(b("v"), second.get(b("k")));
        }
    }

    @Test
    void diskLockCanBeTakenAgainAfterRelease() throws IOException {
        DiskStorage storage = new DiskStorage(dir.resolve("locks"));
        Closeable lock = storage.lock("LOCK");
        assertThrows(IOException.class, () -> storage.lock("LOCK"));
        lock.close();
        storage.lock("LOCK").close();
    }

    @Test
    void aSecondOpenOnTheSimulatedDiskIsRefused() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (Sediment db = Sediment.open(storage, Options.defaults())) {
            assertThrows(IOException.class, () -> Sediment.open(storage, Options.defaults()));
            db.put(b("still"), b("works"));
        }
        Sediment.open(storage, Options.defaults()).close();
    }

    @Test
    void aCrashReleasesTheLock() throws IOException {
        SimStorage storage = new SimStorage(1);
        Sediment.open(storage, Options.defaults());
        storage.crash();
        Sediment.open(storage, Options.defaults()).close();
    }

    @Test
    void aFailedOpenReleasesTheLock() throws IOException {
        SimStorage storage = new SimStorage(1);
        try (LogWriter log = new LogWriter(storage.create(FileNames.log(1)))) {
            log.add(new byte[] {1, 2, 3});
        }
        assertThrows(CorruptionException.class, () -> Sediment.open(storage, Options.defaults()));
        // Still corrupt, but the error is about the data, not a lock left behind by the failed open.
        assertThrows(CorruptionException.class, () -> Sediment.open(storage, Options.defaults()));
    }
}
