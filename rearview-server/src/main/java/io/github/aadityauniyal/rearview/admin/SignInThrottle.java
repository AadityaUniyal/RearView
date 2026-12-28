package io.github.aadityauniyal.rearview.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Slows down guessing at one name's password: after {@link #FREE_FAILURES} failed sign-ins in a row the name is
 * locked for a minute, and each further failure doubles the lock, up to {@link #LONGEST_LOCK}. A success clears
 * the count. Names that have no account are counted too, so a lock does not tell which names exist.
 */
public final class SignInThrottle {

    public static final int FREE_FAILURES = 5;
    public static final Duration FIRST_LOCK = Duration.ofMinutes(1);
    public static final Duration LONGEST_LOCK = Duration.ofMinutes(15);

    /** Names remembered at most; the least recently tried are forgotten first, so guessing cannot fill memory. */
    static final int MAX_NAMES = 10_000;

    private record Failures(int count, Instant lockedUntil) {
    }

    private final Clock clock;
    private final Map<String, Failures> failures = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Failures> eldest) {
            return size() > MAX_NAMES;
        }
    };

    public SignInThrottle(Clock clock) {
        this.clock = clock;
    }

    /** How long until the name may try again, if it is locked now. */
    public synchronized Optional<Duration> lockedFor(String name) {
        Failures held = failures.get(name);
        if (held == null) {
            return Optional.empty();
        }
        Duration left = Duration.between(clock.instant(), held.lockedUntil());
        return left.isNegative() || left.isZero() ? Optional.empty() : Optional.of(left);
    }

    public synchronized void failed(String name) {
        Failures held = failures.getOrDefault(name, new Failures(0, Instant.EPOCH));
        int count = held.count() + 1;
        Instant lockedUntil = held.lockedUntil();
        if (count >= FREE_FAILURES) {
            int doublings = Math.min(count - FREE_FAILURES, 10);
            Duration lock = FIRST_LOCK.multipliedBy(1L << doublings);
            lockedUntil = clock.instant().plus(lock.compareTo(LONGEST_LOCK) > 0 ? LONGEST_LOCK : lock);
        }
        failures.put(name, new Failures(count, lockedUntil));
    }

    public synchronized void succeeded(String name) {
        failures.remove(name);
    }

    synchronized int remembered() {
        return failures.size();
    }
}
