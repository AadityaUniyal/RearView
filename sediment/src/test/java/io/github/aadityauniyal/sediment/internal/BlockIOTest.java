package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class BlockIOTest {

    @Test
    void roundTripsBlocksAtTheirHandles() throws IOException {
        SimStorage storage = new SimStorage(1);
        BlockHandle first;
        BlockHandle second;
        try (WritableFile file = storage.create("t")) {
            first = BlockIO.write(file, new byte[] {1, 2, 3});
            second = BlockIO.write(file, new byte[0]);
        }
        assertEquals(0, first.offset());
        assertEquals(3 + BlockIO.TRAILER_SIZE, second.offset());
        try (ReadableFile file = storage.open("t")) {
            assertArrayEquals(new byte[] {1, 2, 3}, BlockIO.read(file, first));
            assertArrayEquals(new byte[0], BlockIO.read(file, second));
        }
    }

    @Test
    void everyFlippedBitIsCaught() throws IOException {
        byte[] contents = {10, 20, 30, 40};
        byte[] stored = storedBlock(contents);
        for (int at = 0; at < stored.length; at++) {
            for (int bit = 0; bit < 8; bit++) {
                byte[] damaged = stored.clone();
                damaged[at] ^= (byte) (1 << bit);
                ReadableFile file = fileWith(damaged);
                assertThrows(CorruptionException.class,
                        () -> BlockIO.read(file, new BlockHandle(0, contents.length)), "byte " + at + " bit " + bit);
            }
        }
    }

    @Test
    void handlesThatRunPastTheFileAreCorruption() throws IOException {
        ReadableFile file = fileWith(storedBlock(new byte[] {1}));
        assertThrows(CorruptionException.class, () -> BlockIO.read(file, new BlockHandle(0, 100)));
        assertThrows(CorruptionException.class, () -> BlockIO.read(file, new BlockHandle(50, 1)));
        assertThrows(CorruptionException.class, () -> BlockIO.read(file, new BlockHandle(0, Long.MAX_VALUE)));
    }

    @Test
    void handleEncodingRoundTripsAndRejectsJunk() throws CorruptionException {
        BlockHandle handle = BlockHandle.decode(new BlockHandle(123_456_789L, 4096).encode());
        assertEquals(123_456_789L, handle.offset());
        assertEquals(4096, handle.size());
        byte[] trailing = new ByteWriter().writeVarint64(1).writeVarint64(2).writeByte(0).toByteArray();
        assertThrows(CorruptionException.class, () -> BlockHandle.decode(trailing));
    }

    private static byte[] storedBlock(byte[] contents) throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("t")) {
            BlockIO.write(file, contents);
        }
        try (ReadableFile file = storage.open("t")) {
            return file.read(0, (int) file.size());
        }
    }

    private static ReadableFile fileWith(byte[] bytes) throws IOException {
        SimStorage storage = new SimStorage(1);
        try (WritableFile file = storage.create("t")) {
            file.append(bytes);
        }
        return storage.open("t");
    }
}
