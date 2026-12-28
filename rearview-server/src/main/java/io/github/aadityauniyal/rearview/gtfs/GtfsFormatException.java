package io.github.aadityauniyal.rearview.gtfs;

import java.io.IOException;

/** A static GTFS file is missing, malformed or lacks a required column. */
public class GtfsFormatException extends IOException {

    private static final long serialVersionUID = 1L;

    public GtfsFormatException(String message) {
        super(message);
    }
}
