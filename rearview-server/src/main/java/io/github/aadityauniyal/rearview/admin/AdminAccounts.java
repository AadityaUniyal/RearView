package io.github.aadityauniyal.rearview.admin;

import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * The admins who may change what the server serves. Names are short and lower-case; passwords are kept only as
 * slow hashes, and checking one is throttled per name.
 *
 * <p>A password check costs a fraction of a second of CPU on purpose, and anyone can ask for one. So at most
 * {@link #CONCURRENT_CHECKS} run at once, and a sign-in that cannot start one soon is told the server is busy,
 * rather than letting a flood of sign-ins take the CPU from polling and the API.
 */
public final class AdminAccounts {

    /**
     * The outcome of a sign-in. {@code retryAfter} is set when the name is locked, or when the server was too busy
     * to check the password ({@code busy}); a busy answer does not count as a failure.
     */
    public record SignIn(boolean ok, Optional<Duration> retryAfter, boolean busy) {

        static final SignIn OK = new SignIn(true, Optional.empty(), false);
        static final SignIn WRONG = new SignIn(false, Optional.empty(), false);
        static final SignIn BUSY = new SignIn(false, Optional.of(Duration.ofSeconds(1)), true);
    }

    /** Password checks that may run at once. */
    public static final int CONCURRENT_CHECKS = 2;
    /** How long a sign-in waits for a free check before it is told the server is busy. */
    public static final Duration CHECK_WAIT = Duration.ofSeconds(2);

    public static final int MIN_PASSWORD = 12;
    public static final int MAX_PASSWORD = 256;

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9._-]{0,39}");

    private final AtomicReference<AccountStore> store = new AtomicReference<>(new MemoryAccountStore());
    private final PasswordHasher hasher;
    private final SignInThrottle throttle;
    private final Semaphore checks;
    private final Duration checkWait;

    public AdminAccounts(PasswordHasher hasher, SignInThrottle throttle) {
        this(hasher, throttle, new Semaphore(CONCURRENT_CHECKS), CHECK_WAIT);
    }

    /** Accounts whose password checks take a permit from {@code checks}, waiting at most {@code checkWait}. */
    AdminAccounts(PasswordHasher hasher, SignInThrottle throttle, Semaphore checks, Duration checkWait) {
        this.hasher = hasher;
        this.throttle = throttle;
        this.checks = checks;
        this.checkWait = checkWait;
    }

    /** Keeps accounts in this store from now on. */
    public void use(AccountStore accounts) {
        store.set(Objects.requireNonNull(accounts, "accounts"));
    }

    public boolean isEmpty() throws IOException {
        return store.get().isEmpty();
    }

    /** Why a name cannot be an admin's, or empty if it can. */
    public static Optional<String> checkName(String name) {
        return name != null && NAME.matcher(name).matches() ? Optional.empty()
                : Optional.of("a name is 1 to 40 lower-case letters, digits, dots, hyphens or underscores, "
                        + "starting with a letter or digit");
    }

    /** Why a password cannot be used, or empty if it can. */
    public static Optional<String> checkPassword(char[] password) {
        if (password == null || password.length < MIN_PASSWORD) {
            return Optional.of("a password needs at least " + MIN_PASSWORD + " characters");
        }
        if (password.length > MAX_PASSWORD) {
            return Optional.of("a password can have at most " + MAX_PASSWORD + " characters");
        }
        return Optional.empty();
    }

    /** Creates an account; refuses a name already taken, or a name or password the checks above refuse. */
    public synchronized void create(String name, char[] password) throws IOException {
        Optional<String> problem = checkName(name).or(() -> checkPassword(password));
        if (problem.isPresent()) {
            throw new IllegalArgumentException(problem.get());
        }
        if (store.get().hash(name).isPresent()) {
            throw new IllegalArgumentException("there is already an admin named " + name);
        }
        store.get().put(name, hasher.hash(password));
    }

    /**
     * Checks a name and password, unless the name is locked by earlier failures or the server is too busy. A name
     * no account could have is refused at once and not remembered: the rule for names is public, so answering
     * quickly gives nothing away, and remembering such names would let anyone fill memory with long ones.
     */
    public SignIn signIn(String name, char[] password) throws IOException {
        if (name == null || password == null || checkName(name).isPresent()) {
            return SignIn.WRONG;
        }
        Optional<Duration> locked = throttle.lockedFor(name);
        if (locked.isPresent()) {
            return new SignIn(false, locked, false);
        }
        if (password.length > MAX_PASSWORD) {
            throttle.failed(name);
            return SignIn.WRONG;
        }
        try {
            if (!checks.tryAcquire(checkWait.toMillis(), TimeUnit.MILLISECONDS)) {
                return SignIn.BUSY;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return SignIn.BUSY;
        }
        boolean ok;
        try {
            // Checked again: guesses sent side by side may all have passed the first check before any failed.
            locked = throttle.lockedFor(name);
            if (locked.isPresent()) {
                return new SignIn(false, locked, false);
            }
            Optional<String> stored = store.get().hash(name);
            if (stored.isPresent()) {
                ok = hasher.matches(password, stored.get());
            } else {
                hasher.waste(password);
                ok = false;
            }
        } finally {
            checks.release();
        }
        if (ok) {
            throttle.succeeded(name);
            return SignIn.OK;
        }
        throttle.failed(name);
        return SignIn.WRONG;
    }
}
