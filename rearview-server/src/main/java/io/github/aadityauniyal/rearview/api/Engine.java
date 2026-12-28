package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.sediment.Sediment;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * The Sediment engine the server stores its cities in, once whoever starts the server has opened it. Every city
 * shares it: their keys start with their feed numbers. A server whose data is only in memory has none.
 */
@Component
public class Engine {

    private final AtomicReference<Sediment> engine = new AtomicReference<>();

    /** Uses this engine from now on. */
    public void use(Sediment sediment) {
        engine.set(Objects.requireNonNull(sediment, "sediment"));
    }

    /** Stops using the engine, before it is closed. */
    public void clear() {
        engine.set(null);
    }

    public Optional<Sediment> current() {
        return Optional.ofNullable(engine.get());
    }
}
