package io.github.aadityauniyal.rearview.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdminAccountsTest {

    private static final char[] PASSWORD = "correct horse battery".toCharArray();

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-21T08:00:00Z"));
    private final AdminAccounts accounts = new AdminAccounts(new PasswordHasher(1_000), new SignInThrottle(clock));

    @TempDir
    Path directory;

    @Test
    void signsInWithTheRightPasswordOnly() throws IOException {
        assertTrue(accounts.isEmpty());
        accounts.create("asha", PASSWORD.clone());
        assertFalse(accounts.isEmpty());
        assertTrue(accounts.signIn("asha", PASSWORD.clone()).ok());
        assertFalse(accounts.signIn("asha", "correct horse batterY".toCharArray()).ok());
        assertFalse(accounts.signIn("ravi", PASSWORD.clone()).ok(), "no such admin");
        assertFalse(accounts.signIn(null, PASSWORD.clone()).ok());
        assertFalse(accounts.signIn("asha", null).ok());
    }

    @Test
    void refusesPoorNamesAndPasswordsAndATakenName() throws IOException {
        for (String name : new String[] {"", "Asha", "-asha", "a b", "a".repeat(41), "asha/admin"}) {
            assertThrows(IllegalArgumentException.class, () -> accounts.create(name, PASSWORD.clone()), name);
        }
        assertThrows(IllegalArgumentException.class, () -> accounts.create("asha", "short".toCharArray()));
        assertThrows(IllegalArgumentException.class, () -> accounts.create("asha", "x".repeat(257).toCharArray()));
        accounts.create("asha.k-1_", PASSWORD.clone());
        IllegalArgumentException taken = assertThrows(IllegalArgumentException.class,
                () -> accounts.create("asha.k-1_", "another long password".toCharArray()));
        assertEquals("there is already an admin named asha.k-1_", taken.getMessage());
        assertTrue(accounts.signIn("asha.k-1_", PASSWORD.clone()).ok(), "the first password still holds");
    }

    @Test
    void locksANameAfterFiveWrongPasswordsEvenForTheRightOne() throws IOException {
        accounts.create("asha", PASSWORD.clone());
        for (int i = 0; i < 5; i++) {
            assertEquals(Optional.empty(), accounts.signIn("asha", "wrong password!!".toCharArray()).retryAfter());
        }
        AdminAccounts.SignIn locked = accounts.signIn("asha", PASSWORD.clone());
        assertFalse(locked.ok());
        assertEquals(Optional.of(Duration.ofMinutes(1)), locked.retryAfter());
        clock.advance(Duration.ofMinutes(1));
        assertTrue(accounts.signIn("asha", PASSWORD.clone()).ok());
    }

    @Test
    void namesWithNoAccountAreLockedTheSameWay() throws IOException {
        for (int i = 0; i < 5; i++) {
            accounts.signIn("nobody", PASSWORD.clone());
        }
        assertTrue(accounts.signIn("nobody", PASSWORD.clone()).retryAfter().isPresent());
    }

    @Test
    void namesNoAccountCouldHaveAreRefusedWithoutBeingRemembered() throws IOException {
        SignInThrottle throttle = new SignInThrottle(clock);
        AdminAccounts guarded = new AdminAccounts(new PasswordHasher(1_000), throttle);
        for (String name : new String[] {"x".repeat(1_000_000), "Asha", "", "a b"}) {
            for (int i = 0; i < 6; i++) {
                AdminAccounts.SignIn result = guarded.signIn(name, PASSWORD.clone());
                assertFalse(result.ok());
                assertEquals(Optional.empty(), result.retryAfter(), "never locked, as never counted");
            }
        }
        assertEquals(0, throttle.remembered());
    }

    @Test
    void saysTheServerIsBusyWhenNoPasswordCheckIsFree() throws IOException {
        Semaphore checks = new Semaphore(1);
        AdminAccounts gated = new AdminAccounts(new PasswordHasher(1_000), new SignInThrottle(clock), checks,
                Duration.ZERO);
        gated.create("asha", PASSWORD.clone());
        checks.acquireUninterruptibly();
        for (int i = 0; i < 10; i++) {
            AdminAccounts.SignIn busy = gated.signIn("asha", PASSWORD.clone());
            assertFalse(busy.ok());
            assertTrue(busy.busy());
            assertEquals(Optional.of(Duration.ofSeconds(1)), busy.retryAfter());
        }
        checks.release();
        assertTrue(gated.signIn("asha", PASSWORD.clone()).ok(), "busy answers did not count as failures");
        assertEquals(1, checks.availablePermits(), "the check gave its permit back");
    }

    @Test
    void aTooLongPasswordIsRefusedWithoutHashingIt() throws IOException {
        accounts.create("asha", PASSWORD.clone());
        assertFalse(accounts.signIn("asha", "x".repeat(100_000).toCharArray()).ok());
    }

    @Test
    void accountsInTheEngineOutliveIt() throws IOException {
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            SedimentAccountStore store = new SedimentAccountStore(engine);
            assertTrue(store.isEmpty());
            accounts.use(store);
            accounts.create("asha", PASSWORD.clone());
            assertFalse(store.isEmpty());
            assertTrue(store.hash("asha").orElseThrow().startsWith("pbkdf2-sha256$"));
        }
        try (Sediment engine = Sediment.open(directory, Options.defaults())) {
            AdminAccounts reopened = new AdminAccounts(new PasswordHasher(1_000), new SignInThrottle(clock));
            reopened.use(new SedimentAccountStore(engine));
            assertFalse(reopened.isEmpty());
            assertTrue(reopened.signIn("asha", PASSWORD.clone()).ok());
            assertTrue(new SedimentAccountStore(engine).hash("ravi").isEmpty());
        }
    }
}
