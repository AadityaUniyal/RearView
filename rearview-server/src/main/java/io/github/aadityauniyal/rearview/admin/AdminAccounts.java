package io.github.aadityauniyal.rearview.admin;

import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * The admins who may change what the server serves. Names are short and lower-case; passwords are kept only as
 * slow hashes, and checking one is throttled per name.
 */
public final class AdminAccounts {

    /** The outcome of a sign-in. {@code retryAfter} is set only when the name is locked. */
    public record SignIn(boolean ok, Optional<Duration> retryAfter) {

        static final SignIn OK = new SignIn(true, Optional.empty());
        static final SignIn WRONG = new SignIn(false, Optional.empty());
    }

    public static final int MIN_PASSWORD = 12;
    public static final int MAX_PASSWORD = 256;

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9._-]{0,39}");

    private final AtomicReference<AccountStore> store = new AtomicReference<>(new MemoryAccountStore());
    private final PasswordHasher hasher;
    private final SignInThrottle throttle;

    public AdminAccounts(PasswordHasher hasher, SignInThrottle throttle) {
        this.hasher = hasher;
        this.throttle = throttle;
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

    /** Checks a name and password, unless the name is locked by earlier failures. */
    public SignIn signIn(String name, char[] password) throws IOException {
        if (name == null || password == null) {
            return SignIn.WRONG;
        }
        Optional<Duration> locked = throttle.lockedFor(name);
        if (locked.isPresent()) {
            return new SignIn(false, locked);
        }
        if (password.length > MAX_PASSWORD) {
            throttle.failed(name);
            return SignIn.WRONG;
        }
        Optional<String> stored = checkName(name).isEmpty() ? store.get().hash(name) : Optional.empty();
        boolean ok;
        if (stored.isPresent()) {
            ok = hasher.matches(password, stored.get());
        } else {
            hasher.waste(password);
            ok = false;
        }
        if (ok) {
            throttle.succeeded(name);
            return SignIn.OK;
        }
        throttle.failed(name);
        return SignIn.WRONG;
    }
}
