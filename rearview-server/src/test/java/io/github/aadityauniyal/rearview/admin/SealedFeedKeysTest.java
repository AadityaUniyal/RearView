package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Also lets other tests look for a key in a store's files. */
public class SealedFeedKeysTest {

    private static final String KEY = "plain-feed-key-0123456789";

    @TempDir
    Path directory;

    private final MasterKey master = MasterKey.of(MasterKey.generate());

    /** Whether any file under the store holds these bytes. */
    public static boolean anyFileHolds(Path root, byte[] needle) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        for (Path file : files) {
            byte[] bytes = Files.readAllBytes(file);
            outer:
            for (int i = 0; i + needle.length <= bytes.length; i++) {
                for (int j = 0; j < needle.length; j++) {
                    if (bytes[i + j] != needle[j]) {
                        continue outer;
                    }
                }
                return true;
            }
        }
        return false;
    }

    @Test
    void aKeyComesBackAfterAReopenAndIsInNoFileInTheClear() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SealedFeedKeys keys = new SealedFeedKeys(engine, master);
            keys.put("delhi-buses", Secret.of(KEY));
            keys.put("mumbai-buses", Secret.of("another-key"));
            keys.remove("mumbai-buses");
        }
        assertFalse(anyFileHolds(directory, KEY.getBytes(StandardCharsets.UTF_8)), "the key is stored sealed");
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SealedFeedKeys keys = new SealedFeedKeys(engine, master);
            assertEquals(Optional.of(Secret.of(KEY)), keys.get("delhi-buses"));
            assertEquals(Optional.empty(), keys.get("mumbai-buses"));
            assertEquals(Optional.empty(), keys.get("noida-buses"));
        }
    }

    @Test
    void eachWriteIsSealedAfresh() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SealedFeedKeys keys = new SealedFeedKeys(engine, master);
            keys.put("delhi-buses", Secret.of(KEY));
            byte[] first = engine.get(Keys.feedKey("delhi-buses"));
            keys.put("delhi-buses", Secret.of(KEY));
            byte[] second = engine.get(Keys.feedKey("delhi-buses"));
            assertFalse(java.util.Arrays.equals(first, second), "a new nonce each time");
        }
    }

    @Test
    void anotherMasterKeyIsNamedAsTheCause() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            new SealedFeedKeys(engine, master).put("delhi-buses", Secret.of(KEY));
            SealedFeedKeys other = new SealedFeedKeys(engine, MasterKey.of(MasterKey.generate()));
            IOException e = assertThrows(IOException.class, () -> other.get("delhi-buses"));
            assertTrue(e.getMessage().contains("sealed with another master key"), e.getMessage());
        }
    }

    @Test
    void aChangedOrMovedSealedKeyDoesNotOpen() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SealedFeedKeys keys = new SealedFeedKeys(engine, master);
            keys.put("delhi-buses", Secret.of(KEY));
            byte[] sealed = engine.get(Keys.feedKey("delhi-buses"));

            // Copied to another feed's place, it is refused: the feed is part of what was sealed.
            engine.put(Keys.feedKey("mumbai-buses"), sealed);
            IOException moved = assertThrows(IOException.class, () -> keys.get("mumbai-buses"));
            assertTrue(moved.getMessage().contains("changed or damaged"), moved.getMessage());

            byte[] flipped = sealed.clone();
            flipped[flipped.length - 1] ^= 1;
            engine.put(Keys.feedKey("delhi-buses"), flipped);
            assertThrows(IOException.class, () -> keys.get("delhi-buses"));
        }
    }

    @Test
    void aMasterKeyIsThirtyTwoBytesAndNeverShown() {
        String text = MasterKey.generate();
        assertEquals(44, text.length());
        assertEquals("MasterKey[redacted]", MasterKey.of(text).toString());
        String tooShort = "c2hvcnQta2V5";
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> MasterKey.of(tooShort));
        assertFalse(e.getMessage().contains(tooShort));
        assertThrows(IllegalArgumentException.class, () -> MasterKey.of("not base64 at all!"));
        assertEquals(Optional.empty(), MasterKey.from(java.util.Map.of()));
        assertTrue(MasterKey.from(java.util.Map.of(MasterKey.VARIABLE, text)).isPresent());
    }
}
