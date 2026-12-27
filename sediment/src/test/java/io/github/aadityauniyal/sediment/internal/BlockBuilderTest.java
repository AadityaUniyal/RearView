package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Bytes;
import io.github.aadityauniyal.sediment.CorruptionException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class BlockBuilderTest {

    @Test
    void storesOnlyTheDifferingSuffixOfEachKey() throws CorruptionException {
        BlockBuilder builder = new BlockBuilder(16, Bytes.COMPARATOR);
        builder.add(b("route-534"), b("x"));
        builder.add(b("route-535"), b("y"));
        byte[] block = builder.finish();

        ByteReader reader = new ByteReader(block);
        assertEquals(0, reader.readVarint32());
        assertEquals(9, reader.readVarint32());
        assertEquals(1, reader.readVarint32());
        assertArrayEquals(b("route-534"), reader.readBytes(9));
        assertArrayEquals(b("x"), reader.readBytes(1));

        // The second key shares "route-53" with the first and stores only "5".
        assertEquals(8, reader.readVarint32());
        assertEquals(1, reader.readVarint32());
        assertEquals(1, reader.readVarint32());
        assertArrayEquals(b("5"), reader.readBytes(1));
        assertArrayEquals(b("y"), reader.readBytes(1));

        assertEquals(0, reader.readFixed32());
        assertEquals(1, reader.readFixed32());
        assertEquals(0, reader.remaining());
    }

    @Test
    void writesAFullKeyAtEveryRestartPoint() throws CorruptionException {
        BlockBuilder builder = new BlockBuilder(2, Bytes.COMPARATOR);
        for (String key : new String[] {"aa", "ab", "ac", "ad", "ae"}) {
            builder.add(b(key), new byte[0]);
        }
        byte[] block = builder.finish();

        // 5 entries with restarts every 2: entries 0, 2 and 4 start restart points.
        ByteReader trailer = new ByteReader(block, block.length - 16, 16);
        int first = trailer.readFixed32();
        int second = trailer.readFixed32();
        int third = trailer.readFixed32();
        assertEquals(3, trailer.readFixed32());
        assertEquals(0, first);
        for (int offset : new int[] {second, third}) {
            ByteReader entry = new ByteReader(block, offset, block.length - offset);
            assertEquals(0, entry.readVarint32(), "restart entries share nothing with the previous key");
            assertEquals(2, entry.readVarint32());
        }
        assertTrue(second < third);
    }

    @Test
    void estimatedSizeMatchesTheFinishedSize() {
        BlockBuilder builder = new BlockBuilder(4, Bytes.COMPARATOR);
        for (int i = 0; i < 50; i++) {
            builder.add(b(String.format("key%03d", i)), b("value" + i));
        }
        int estimate = builder.estimatedSize();
        assertEquals(estimate, builder.finish().length);
    }

    @Test
    void rejectsKeysOutOfOrder() {
        BlockBuilder builder = new BlockBuilder(16, Bytes.COMPARATOR);
        builder.add(b("b"), b("1"));
        assertThrows(IllegalArgumentException.class, () -> builder.add(b("a"), b("2")));
        assertThrows(IllegalArgumentException.class, () -> builder.add(b("b"), b("2")));
    }

    @Test
    void resetStartsAnEmptyBlock() {
        BlockBuilder builder = new BlockBuilder(16, Bytes.COMPARATOR);
        builder.add(b("z"), b("1"));
        builder.finish();
        assertThrows(IllegalStateException.class, () -> builder.add(b("zz"), b("2")));

        builder.reset();
        assertTrue(builder.isEmpty());
        builder.add(b("a"), b("1"));
        assertEquals(1, builder.entries());
        assertArrayEquals(b("a"), builder.lastKey());
    }

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
