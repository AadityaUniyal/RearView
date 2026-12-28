package io.github.aadityauniyal.rearview.api;

/** A request the API cannot answer as asked: answered with 400 and a message saying what to change. */
public final class BadRequestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public BadRequestException(String message) {
        super(message, null, false, false);
    }
}
