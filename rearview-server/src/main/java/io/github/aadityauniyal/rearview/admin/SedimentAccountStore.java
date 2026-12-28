package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.core.KeySpace;
import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.sediment.Cursor;
import io.github.aadityauniyal.sediment.Sediment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Accounts in the server's own key range of the engine, so they survive restarts and crashes with the data. */
public final class SedimentAccountStore implements AccountStore {

    private static final byte VERSION = 1;

    private final Sediment engine;

    public SedimentAccountStore(Sediment engine) {
        this.engine = engine;
    }

    @Override
    public Optional<String> hash(String name) throws IOException {
        byte[] value = engine.get(Keys.admin(name));
        if (value == null) {
            return Optional.empty();
        }
        if (value.length == 0 || value[0] != VERSION) {
            throw new IOException("an admin account stored in a form this version cannot read");
        }
        return Optional.of(new String(value, 1, value.length - 1, StandardCharsets.UTF_8));
    }

    @Override
    public void put(String name, String hash) throws IOException {
        byte[] text = hash.getBytes(StandardCharsets.UTF_8);
        byte[] value = new byte[text.length + 1];
        value[0] = VERSION;
        System.arraycopy(text, 0, value, 1, text.length);
        engine.put(Keys.admin(name), value);
        engine.sync();
    }

    @Override
    public boolean isEmpty() throws IOException {
        byte[] prefix = Keys.spacePrefix(Keys.SERVER, KeySpace.ADMINS);
        try (Cursor cursor = engine.scan(prefix, Keys.prefixEnd(prefix))) {
            return !cursor.next();
        }
    }
}
