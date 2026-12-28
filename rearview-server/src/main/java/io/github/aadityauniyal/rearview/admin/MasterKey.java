package io.github.aadityauniyal.rearview.admin;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The key that encrypts feed keys in the store. It comes from the server's environment, as 32 random bytes in
 * base64, and is never stored with the data: a copy of the store alone does not give away any feed's key. Losing
 * it loses the stored feed keys, which then have to be entered again.
 */
public final class MasterKey {

    /** The environment variable that holds it. */
    public static final String VARIABLE = "REARVIEW_MASTER_KEY";

    private static final int BYTES = 32;

    private final SecretKeySpec key;
    private final byte[] fingerprint;

    private MasterKey(byte[] bytes) {
        this.key = new SecretKeySpec(bytes, "AES");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes, "HmacSHA256"));
            // Tells a store sealed with another master key from a damaged one, without giving the key away.
            this.fingerprint = Arrays.copyOf(mac.doFinal("RearView master key check 1".getBytes(
                    StandardCharsets.US_ASCII)), 8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every JDK has HMAC-SHA-256", e);
        }
        Arrays.fill(bytes, (byte) 0);
    }

    /** Reads a master key from its base64 text; the message of a refusal never holds the text. */
    public static MasterKey of(String base64) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.strip());
        } catch (IllegalArgumentException e) {
            bytes = new byte[0];
        }
        if (bytes.length != BYTES) {
            Arrays.fill(bytes, (byte) 0);
            throw new IllegalArgumentException(VARIABLE + " must be " + BYTES + " random bytes in base64 (44 "
                    + "characters); make one with: new-master-key");
        }
        return new MasterKey(bytes);
    }

    /** The master key in an environment, if it has one. */
    public static Optional<MasterKey> from(Map<String, String> environment) {
        String text = environment.get(VARIABLE);
        return text == null || text.isBlank() ? Optional.empty() : Optional.of(of(text));
    }

    /** A new master key, as base64. */
    public static String generate() {
        byte[] bytes = new byte[BYTES];
        new SecureRandom().nextBytes(bytes);
        String text = Base64.getEncoder().encodeToString(bytes);
        Arrays.fill(bytes, (byte) 0);
        return text;
    }

    SecretKeySpec aes() {
        return key;
    }

    byte[] fingerprint() {
        return fingerprint.clone();
    }

    @Override
    public String toString() {
        return "MasterKey[redacted]";
    }
}
