package io.github.aadityauniyal.sediment.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SimStorageTest {

    @Test
    void syncedBytesSurviveACrash() throws IOException {
        SimStorage storage = new SimStorage(1);
        WritableFile file = storage.create("a");
        storage.syncDirectory();
        file.append(new byte[] {1, 2, 3});
        file.sync();

        storage.crash();

        assertArrayEquals(new byte[] {1, 2, 3}, readAll(storage, "a"));
    }

    @Test
    void unsyncedBytesSurviveOnlyAsAPrefix() throws IOException {
        Set<Integer> lengthsSeen = new HashSet<>();
        for (long seed = 0; seed < 200; seed++) {
            SimStorage storage = new SimStorage(seed);
            WritableFile file = storage.create("a");
            storage.syncDirectory();
            file.append(new byte[] {1, 2});
            file.sync();
            file.append(new byte[] {3, 4, 5, 6});

            storage.crash();

            byte[] after = readAll(storage, "a");
            assertTrue(after.length >= 2 && after.length <= 6, "length " + after.length);
            assertArrayEquals(Arrays.copyOf(new byte[] {1, 2, 3, 4, 5, 6}, after.length), after);
            lengthsSeen.add(after.length);
        }
        // Every tear point, from "nothing unsynced kept" to "everything kept", should occur.
        assertEquals(Set.of(2, 3, 4, 5, 6), lengthsSeen);
    }

    @Test
    void filesCreatedSinceTheLastDirectorySyncDisappear() throws IOException {
        SimStorage storage = new SimStorage(1);
        WritableFile file = storage.create("new");
        file.append(new byte[] {1});
        file.sync();

        storage.crash();

        assertFalse(storage.exists("new"));
    }

    @Test
    void renamesAndDeletesAreUndoneWithoutADirectorySync() throws IOException {
        SimStorage storage = new SimStorage(1);
        storage.create("a").close();
        storage.create("b").close();
        storage.syncDirectory();

        storage.rename("a", "c");
        storage.delete("b");
        assertEquals(List.of("c"), storage.list());

        storage.crash();
        assertEquals(List.of("a", "b"), storage.list());

        storage.rename("a", "c");
        storage.syncDirectory();
        storage.crash();
        assertEquals(List.of("b", "c"), storage.list());
    }

    @Test
    void handlesFromBeforeACrashStopWorking() throws IOException {
        SimStorage storage = new SimStorage(1);
        WritableFile writer = storage.create("a");
        storage.syncDirectory();
        ReadableFile reader = storage.open("a");

        storage.crash();

        assertThrows(IOException.class, () -> writer.append(new byte[] {1}));
        assertThrows(IOException.class, writer::sync);
        assertThrows(IOException.class, reader::size);
    }

    @Test
    void sameSeedTearsTheSameWay() throws IOException {
        assertArrayEquals(tornContents(7), tornContents(7));
    }

    @Test
    void syncFileMakesAnotherHandlesWritesDurable() throws IOException {
        SimStorage storage = new SimStorage(1);
        WritableFile file = storage.create("a");
        storage.syncDirectory();
        file.append(new byte[] {1, 2, 3, 4});

        storage.syncFile("a");
        storage.crash();

        assertArrayEquals(new byte[] {1, 2, 3, 4}, readAll(storage, "a"));
        assertThrows(java.nio.file.NoSuchFileException.class, () -> storage.syncFile("missing"));
    }

    @Test
    void countsSyncCalls() throws IOException {
        SimStorage storage = new SimStorage(1);
        WritableFile file = storage.create("a");
        file.sync();
        file.sync();
        assertEquals(2, storage.syncCalls());
    }

    private static byte[] tornContents(long seed) throws IOException {
        SimStorage storage = new SimStorage(seed);
        WritableFile file = storage.create("a");
        storage.syncDirectory();
        file.append(new byte[100]);
        storage.crash();
        return readAll(storage, "a");
    }

    private static byte[] readAll(Storage storage, String name) throws IOException {
        try (ReadableFile file = storage.open(name)) {
            return file.read(0, (int) file.size());
        }
    }
}
