package io.github.aadityauniyal.sediment;

/** Settings for opening a database. Immutable: each {@code with...} method returns a changed copy. */
public final class Options {

    private Options() {
    }

    public static Options defaults() {
        return new Options();
    }
}
