package io.github.aadityauniyal.rearview.feed;

import java.util.Objects;

/**
 * A value that must never be printed: a feed's API key. {@link #toString()} hides it, so a secret that ends up in
 * a log line, an exception message or a record's {@code toString} shows as {@code [redacted]}. Code that needs the
 * value calls {@link #reveal()}, which makes every use easy to find.
 */
public final class Secret {

    private final String value;

    private Secret(String value) {
        this.value = value;
    }

    public static Secret of(String value) {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("a secret cannot be blank");
        }
        return new Secret(value);
    }

    /** The secret itself. Only pass it to the code that sends it to the feed. */
    public String reveal() {
        return value;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Secret that && value.equals(that.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return "[redacted]";
    }
}
