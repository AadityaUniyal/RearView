package io.github.aadityauniyal.rearview.admin;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Slow, salted password hashes: PBKDF2 with HMAC-SHA-256, which the JDK provides. Each guess at a stored hash
 * costs as many HMAC rounds as the hash was made with, 600,000 by default, the figure OWASP gives for this
 * function. The rounds are stored in the hash, so raising them later leaves older hashes readable.
 *
 * <p>A hash reads {@code pbkdf2-sha256$rounds$salt$hash}, salt and hash in Base64.
 */
public final class PasswordHasher {

    public static final int DEFAULT_ROUNDS = 600_000;

    private static final String SCHEME = "pbkdf2-sha256";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;

    private final int rounds;
    private final SecureRandom random = new SecureRandom();

    public PasswordHasher() {
        this(DEFAULT_ROUNDS);
    }

    /** A hasher that makes hashes with fewer or more rounds; fewer only makes tests faster. */
    public PasswordHasher(int rounds) {
        if (rounds < 1) {
            throw new IllegalArgumentException("rounds must be positive");
        }
        this.rounds = rounds;
    }

    /** A new hash of a password, with a salt of its own. */
    public String hash(char[] password) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        Base64.Encoder base64 = Base64.getEncoder().withoutPadding();
        return SCHEME + "$" + rounds + "$" + base64.encodeToString(salt) + "$"
                + base64.encodeToString(derive(password, salt, rounds));
    }

    /** Whether a password is the one a hash was made from. A hash this class cannot read matches nothing. */
    public boolean matches(char[] password, String stored) {
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !parts[0].equals(SCHEME)) {
            return false;
        }
        int storedRounds;
        byte[] salt;
        byte[] expected;
        try {
            storedRounds = Integer.parseInt(parts[1]);
            salt = Base64.getDecoder().decode(parts[2]);
            expected = Base64.getDecoder().decode(parts[3]);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (storedRounds < 1) {
            return false;
        }
        return MessageDigest.isEqual(expected, derive(password, salt, storedRounds));
    }

    /** Spends as long as checking a password, for a name that has no account, so timing does not tell. */
    public void waste(char[] password) {
        derive(password, new byte[SALT_BYTES], rounds);
    }

    private static byte[] derive(char[] password, byte[] salt, int rounds) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, rounds, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("the JDK lacks PBKDF2WithHmacSHA256", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** Overwrites a password held in memory once it is no longer needed. */
    public static void clear(char[] password) {
        Arrays.fill(password, '\0');
    }
}
