package io.github.aadityauniyal.rearview.sim;

/** Where a simulated bus truly is: degrees, degrees clockwise from north, and metres per second. */
public record SimulatedPosition(double latitude, double longitude, double bearing, double speed) {
}
