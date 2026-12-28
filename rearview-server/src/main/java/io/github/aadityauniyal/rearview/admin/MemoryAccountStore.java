package io.github.aadityauniyal.rearview.admin;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Accounts held in memory, for a server whose data does not outlive it. */
public final class MemoryAccountStore implements AccountStore {

    private final Map<String, String> hashes = new ConcurrentHashMap<>();

    @Override
    public Optional<String> hash(String name) {
        return Optional.ofNullable(hashes.get(name));
    }

    @Override
    public void put(String name, String hash) {
        hashes.put(name, hash);
    }

    @Override
    public boolean isEmpty() {
        return hashes.isEmpty();
    }
}
