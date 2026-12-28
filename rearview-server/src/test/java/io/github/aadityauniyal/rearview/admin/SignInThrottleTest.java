package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SignInThrottleTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-21T08:00:00Z"));
    private final SignInThrottle throttle = new SignInThrottle(clock);

    private void fail(String name, int times) {
        for (int i = 0; i < times; i++) {
            throttle.failed(name);
        }
    }

    @Test
    void locksANameAfterFiveFailuresInARow() {
        fail("asha", 4);
        assertEquals(Optional.empty(), throttle.lockedFor("asha"));
        throttle.failed("asha");
        assertEquals(Optional.of(Duration.ofMinutes(1)), throttle.lockedFor("asha"));
        assertEquals(Optional.empty(), throttle.lockedFor("ravi"), "other names are not locked");
        clock.advance(Duration.ofSeconds(59));
        assertEquals(Optional.of(Duration.ofSeconds(1)), throttle.lockedFor("asha"));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(Optional.empty(), throttle.lockedFor("asha"));
    }

    @Test
    void eachFurtherFailureDoublesTheLockUpToFifteenMinutes() {
        fail("asha", 5);
        long[] minutes = {2, 4, 8, 15, 15};
        for (long expected : minutes) {
            clock.advance(Duration.ofHours(1));
            throttle.failed("asha");
            assertEquals(Optional.of(Duration.ofMinutes(expected)), throttle.lockedFor("asha"));
        }
    }

    @Test
    void aSuccessClearsTheCount() {
        fail("asha", 4);
        throttle.succeeded("asha");
        fail("asha", 4);
        assertEquals(Optional.empty(), throttle.lockedFor("asha"));
    }

    @Test
    void forgetsTheLeastRecentlyTriedNamesBeyondItsLimit() {
        for (int i = 0; i < SignInThrottle.MAX_NAMES + 100; i++) {
            throttle.failed("guess-" + i);
        }
        assertEquals(SignInThrottle.MAX_NAMES, throttle.remembered());
        fail("asha", 5);
        assertTrue(throttle.lockedFor("asha").isPresent());
    }
}
