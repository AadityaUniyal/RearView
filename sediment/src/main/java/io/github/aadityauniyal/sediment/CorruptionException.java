package io.github.aadityauniyal.sediment;

import java.io.IOException;

/** Stored data failed a check: a bad checksum, an impossible length, or bytes that do not decode. */
public class CorruptionException extends IOException {

    private static final long serialVersionUID = 1L;

    public CorruptionException(String message) {
        super(message);
    }
}
