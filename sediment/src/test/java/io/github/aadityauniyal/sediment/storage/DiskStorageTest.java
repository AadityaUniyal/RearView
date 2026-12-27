package io.github.aadityauniyal.sediment.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiskStorageTest {

    @TempDir
    Path dir;

    private DiskStorage storage;

    @BeforeEach
    void setUp() throws IOException {
        storage = new DiskStorage(dir.resolve("db"));
    }

    @Test
    void appendedBytesCanBeReadBack() throws IOException {
        try (WritableFile file = storage.create("a.log")) {
            file.append(bytes("hello "));
            file.append(bytes("world"));
            file.sync();
            assertEquals(11, file.size());
        }
        try (ReadableFile file = storage.open("a.log")) {
            assertEquals(11, file.size());
            assertArrayEquals(bytes("world"), file.read(6, 5));
        }
    }

    @Test
    void createReplacesAnExistingFile() throws IOException {
        try (WritableFile file = storage.create("a")) {
            file.append(bytes("long old content"));
        }
        try (WritableFile file = storage.create("a")) {
            file.append(bytes("new"));
        }
        try (ReadableFile file = storage.open("a")) {
            assertEquals(3, file.size());
        }
    }

    @Test
    void readingPastTheEndFails() throws IOException {
        try (WritableFile file = storage.create("a")) {
            file.append(bytes("abc"));
        }
        try (ReadableFile file = storage.open("a")) {
            assertThrows(EOFException.class, () -> file.read(1, 3));
        }
    }

    @Test
    void listsDeletesAndRenames() throws IOException {
        storage.create("b").close();
        storage.create("a").close();
        assertEquals(List.of("a", "b"), storage.list());

        storage.rename("a", "b");
        assertEquals(List.of("b"), storage.list());

        storage.syncFile("b");
        storage.delete("b");
        assertFalse(storage.exists("b"));
        assertTrue(storage.list().isEmpty());
        storage.syncDirectory();
    }

    @Test
    void missingFilesAreReported() {
        assertThrows(NoSuchFileException.class, () -> storage.open("missing"));
        assertThrows(NoSuchFileException.class, () -> storage.delete("missing"));
    }

    @Test
    void namesCannotEscapeTheDirectory() {
        assertThrows(IllegalArgumentException.class, () -> storage.create("../outside"));
        assertThrows(IllegalArgumentException.class, () -> storage.create(".."));
        assertThrows(IllegalArgumentException.class, () -> storage.create("a/b"));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
