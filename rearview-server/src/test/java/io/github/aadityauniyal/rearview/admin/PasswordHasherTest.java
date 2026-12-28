package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher(1_000);

    @Test
    void aHashMatchesItsPasswordAndNoOther() {
        String hash = hasher.hash("correct horse battery".toCharArray());
        assertTrue(hasher.matches("correct horse battery".toCharArray(), hash));
        assertFalse(hasher.matches("correct horse batterY".toCharArray(), hash));
        assertFalse(hasher.matches("".toCharArray(), hash));
    }

    @Test
    void keepsNeitherThePasswordNorASharedSalt() {
        String first = hasher.hash("correct horse battery".toCharArray());
        String second = hasher.hash("correct horse battery".toCharArray());
        assertNotEquals(first, second, "each hash has its own salt");
        assertFalse(first.contains("correct"));
        String[] parts = first.split("\\$");
        assertEquals(4, parts.length);
        assertEquals("pbkdf2-sha256", parts[0]);
        assertEquals("1000", parts[1]);
    }

    @Test
    void checksWithTheRoundsAHashWasMadeWith() {
        String older = hasher.hash("correct horse battery".toCharArray());
        assertTrue(new PasswordHasher(2_000).matches("correct horse battery".toCharArray(), older),
                "raising the rounds leaves older hashes readable");
        assertEquals(String.valueOf(PasswordHasher.DEFAULT_ROUNDS), new PasswordHasher().hash("x".toCharArray())
                .split("\\$")[1]);
    }

    @Test
    void aHashItCannotReadMatchesNothing() {
        char[] password = "correct horse battery".toCharArray();
        for (String stored : new String[] {"", "plain", "md5$1$abc$def", "pbkdf2-sha256$x$abc$def",
            "pbkdf2-sha256$0$abc$def", "pbkdf2-sha256$1000$!!$def", "pbkdf2-sha256$1000$abc"}) {
            assertFalse(hasher.matches(password, stored), stored);
        }
    }

    @Test
    void clearsAPasswordHeldInMemory() {
        char[] password = "correct horse battery".toCharArray();
        PasswordHasher.clear(password);
        for (char c : password) {
            assertEquals('\0', c);
        }
    }
}
