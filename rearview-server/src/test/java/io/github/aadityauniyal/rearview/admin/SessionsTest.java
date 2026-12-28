package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SessionsTest {

    private static final Instant START = Instant.parse("2026-12-21T08:00:00Z");

    private final MutableClock clock = new MutableClock(START);
    private final Sessions sessions = new Sessions(clock);

    @Test
    void aTokenFindsItsSession() {
        String token = sessions.start("asha");
        Sessions.Session session = sessions.use(token).orElseThrow();
        assertEquals("asha", session.name());
        assertEquals(START, session.signedInAt());
        assertEquals(START.plus(Sessions.IDLE), session.expiresAt());
        assertTrue(token.length() >= 43, "256 random bits");
        assertNotEquals(token, sessions.start("asha"), "every sign-in gets its own token");
        assertTrue(sessions.use("not a token").isEmpty());
        assertTrue(sessions.use(null).isEmpty());
    }

    @Test
    void endsAfterThirtyIdleMinutes() {
        String token = sessions.start("asha");
        clock.advance(Sessions.IDLE.minusSeconds(1));
        assertTrue(sessions.use(token).isPresent(), "using it puts off its end");
        clock.advance(Sessions.IDLE.minusSeconds(1));
        assertTrue(sessions.use(token).isPresent());
        clock.advance(Sessions.IDLE);
        assertTrue(sessions.use(token).isEmpty());
        clock.advance(Duration.ofSeconds(-1));
        assertTrue(sessions.use(token).isEmpty(), "an ended session stays ended");
    }

    @Test
    void endsTwelveHoursAfterSignInHoweverMuchItIsUsed() {
        String token = sessions.start("asha");
        for (int i = 0; i < 12 * 3; i++) {
            clock.advance(Duration.ofMinutes(20));
            if (i < 12 * 3 - 1) {
                assertTrue(sessions.use(token).isPresent(), "after " + (i + 1) * 20 + " minutes");
            }
        }
        assertTrue(sessions.use(token).isEmpty());
    }

    @Test
    void theLastExpiryIsTheTwelveHourOne() {
        String token = sessions.start("asha");
        for (int i = 0; i < 35; i++) {
            clock.advance(Duration.ofMinutes(20));
            sessions.use(token);
        }
        // 11 h 40 min in: thirty idle minutes would run past twelve hours, so twelve hours it is.
        assertEquals(START.plus(Sessions.LONGEST), sessions.use(token).orElseThrow().expiresAt());
    }

    @Test
    void signingOutEndsOnlyThatSession() {
        String first = sessions.start("asha");
        String second = sessions.start("asha");
        sessions.end(first);
        assertTrue(sessions.use(first).isEmpty());
        assertTrue(sessions.use(second).isPresent());
    }

    @Test
    void endedSessionsAreDroppedFromMemory() {
        sessions.start("asha");
        sessions.start("ravi");
        clock.advance(Sessions.IDLE);
        sessions.start("meera");
        assertEquals(1, sessions.held());
    }
}
