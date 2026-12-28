package io.github.aadityauniyal.rearview.admin;

import java.io.IOException;
import java.util.Optional;

/** Where admin accounts are kept: each name with its password hash. */
public interface AccountStore {

    /** The hash stored for a name. */
    Optional<String> hash(String name) throws IOException;

    /** Stores a name's hash, replacing any it had. */
    void put(String name, String hash) throws IOException;

    /** Whether there is no account at all. */
    boolean isEmpty() throws IOException;
}
