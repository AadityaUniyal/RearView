package io.github.aadityauniyal.rearview.gtfs;

/** A row of stops.txt, with its position in degrees. */
public record Stop(String id, String name, double latitude, double longitude) {
}
