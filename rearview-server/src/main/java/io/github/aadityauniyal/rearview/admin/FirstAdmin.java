package io.github.aadityauniyal.rearview.admin;

import java.io.IOException;
import java.io.PrintStream;
import java.util.Arrays;
import java.util.Optional;

/** Creates an admin from answers at the console: a name, and a password typed twice. */
public final class FirstAdmin {

    /** Tries before giving up, so a script feeding the console nothing cannot loop forever. */
    static final int ATTEMPTS = 3;

    private FirstAdmin() {
    }

    /**
     * Asks for a name, unless one is given, and a password, and creates the account. Returns whether it did;
     * problems are said on {@code err} and asked again. The password never appears in any output.
     */
    public static boolean create(AdminAccounts accounts, Prompt prompt, Optional<String> givenName, PrintStream err)
            throws IOException {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            String name = givenName.orElseGet(() -> prompt.line("Name for the admin: "));
            if (name == null) {
                return false;
            }
            name = name.trim();
            Optional<String> badName = AdminAccounts.checkName(name);
            if (badName.isPresent()) {
                err.println(badName.get());
                if (givenName.isPresent()) {
                    return false;
                }
                continue;
            }
            char[] password = prompt.password("Password (at least " + AdminAccounts.MIN_PASSWORD
                    + " characters): ");
            char[] again = null;
            try {
                if (password == null) {
                    return false;
                }
                Optional<String> badPassword = AdminAccounts.checkPassword(password);
                if (badPassword.isPresent()) {
                    err.println(badPassword.get());
                    continue;
                }
                again = prompt.password("The same password again: ");
                if (again == null) {
                    return false;
                }
                if (!Arrays.equals(password, again)) {
                    err.println("the two passwords differ");
                    continue;
                }
                try {
                    accounts.create(name, password);
                } catch (IllegalArgumentException e) {
                    err.println(e.getMessage());
                    if (givenName.isPresent()) {
                        return false;
                    }
                    continue;
                }
                err.println("created admin " + name);
                return true;
            } finally {
                if (password != null) {
                    PasswordHasher.clear(password);
                }
                if (again != null) {
                    PasswordHasher.clear(again);
                }
            }
        }
        err.println("no admin created");
        return false;
    }
}
