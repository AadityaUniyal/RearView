package io.github.aadityauniyal.rearview.feed;

import java.io.IOException;

/** The bytes a feed returned are not a GTFS-Realtime message. */
public class FeedFormatException extends IOException {

    private static final long serialVersionUID = 1L;

    public FeedFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
