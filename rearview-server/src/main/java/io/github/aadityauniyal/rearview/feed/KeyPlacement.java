package io.github.aadityauniyal.rearview.feed;

/** Where a feed expects its API key in each request. */
public enum KeyPlacement {
    /** The feed needs no key. */
    NONE,
    /** The key goes in the query string, as {@code ?name=key}. */
    QUERY_PARAMETER,
    /** The key goes in a request header, as {@code name: key}. */
    HEADER
}
