package io.github.aadityauniyal.rearview.api;

/** Something a URL names does not exist: answered with 404 and a short message. */
public final class NotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NotFoundException(String message) {
        super(message, null, false, false);
    }
}
