package io.github.aadityauniyal.rearview.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Signed-in admins. A session is a random 256-bit token the client sends back in each request; it ends after
 * {@link #IDLE} without a request, or {@link #LONGEST} after sign-in whatever happens, or when the admin signs out.
 * Only a SHA-256 of each token is held, and nothing is written to disk: a restart signs everyone out.
 */
public final class Sessions {

    public static final Duration IDLE = Duration.ofMinutes(30);
    public static final Duration LONGEST = Duration.ofHours(12);

    /** A session as its holder sees it. */
    public record Session(String name, Instant signedInAt, Instant expiresAt) {
    }

    private record Held(String name, Instant signedInAt, Instant lastUsed) {

        Instant expiresAt() {
            Instant idle = lastUsed.plus(IDLE);
            Instant longest = signedInAt.plus(LONGEST);
            return idle.isBefore(longest) ? idle : longest;
        }
    }

    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Held> byTokenHash = new HashMap<>();

    public Sessions(Clock clock) {
        this.clock = clock;
    }

    /** Starts a session and returns its token, which is not kept and cannot be shown again. */
    public synchronized String start(String name) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        removeExpired(now);
        byTokenHash.put(digest(token), new Held(name, now, now));
        return token;
    }

    /** The session a token belongs to, if it has not ended; using it puts off its idle end. */
    public synchronized Optional<Session> use(String token) {
        if (token == null) {
            return Optional.empty();
        }
        String key = digest(token);
        Held held = byTokenHash.get(key);
        Instant now = clock.instant();
        if (held == null || !now.isBefore(held.expiresAt())) {
            byTokenHash.remove(key);
            return Optional.empty();
        }
        Held used = new Held(held.name(), held.signedInAt(), now);
        byTokenHash.put(key, used);
        return Optional.of(new Session(used.name(), used.signedInAt(), used.expiresAt()));
    }

    /** Ends the session a token belongs to, if any. */
    public synchronized void end(String token) {
        if (token != null) {
            byTokenHash.remove(digest(token));
        }
    }

    synchronized int held() {
        return byTokenHash.size();
    }

    private void removeExpired(Instant now) {
        byTokenHash.values().removeIf(held -> !now.isBefore(held.expiresAt()));
    }

    private static String digest(String token) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("the JDK lacks SHA-256", e);
        }
    }
}
