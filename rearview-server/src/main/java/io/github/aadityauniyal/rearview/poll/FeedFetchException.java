package io.github.aadityauniyal.rearview.poll;

import java.io.IOException;

/**
 * A fetch failed. The message names the feed's URL without its key and never carries the underlying exception,
 * whose message could hold the full request URL.
 */
public class FeedFetchException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public FeedFetchException(String message, int status) {
        super(message);
        this.status = status;
    }

    /** The HTTP status, or 0 if no response came back. */
    public int status() {
        return status;
    }
}
