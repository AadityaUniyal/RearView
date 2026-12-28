package io.github.aadityauniyal.rearview.core;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * One vehicle's position at one moment, as RearView stores it.
 *
 * <p>Positions are whole microdegrees (about 0.1 m), bearings whole hundredths of a degree and speeds whole
 * centimetres per second, so a ping encodes to the same bytes on every machine and two copies of one report
 * compare equal. A missing bearing or speed is {@link #NONE}.
 *
 * @param feed                the feed's number, 0 to 65535, which starts every key
 * @param vehicleId           the vehicle, at most {@link #MAX_ID_BYTES} bytes of UTF-8
 * @param timestampMillis     when the vehicle measured the position, ms since 1970
 * @param latitudeE6          latitude in microdegrees
 * @param longitudeE6         longitude in microdegrees
 * @param bearingCentidegrees 0 to 35999, or {@link #NONE}
 * @param speedCmPerSecond    0 to 65534, or {@link #NONE}
 * @param routeId             empty if the vehicle gave no trip
 * @param tripId              empty if the vehicle gave no trip
 * @param receivedAtMillis    when RearView fetched it, ms since 1970
 * @param timestampFromHeader true if the vehicle gave no time and the feed header's time was used instead
 */
public record Ping(
        int feed,
        String vehicleId,
        long timestampMillis,
        int latitudeE6,
        int longitudeE6,
        int bearingCentidegrees,
        int speedCmPerSecond,
        String routeId,
        String tripId,
        long receivedAtMillis,
        boolean timestampFromHeader) {

    public static final int NONE = -1;
    public static final int MAX_FEED = 0xFFFF;
    public static final int MAX_ID_BYTES = 255;
    public static final int MAX_SPEED = 0xFFFE;

    public Ping {
        Objects.requireNonNull(vehicleId, "vehicleId");
        Objects.requireNonNull(routeId, "routeId");
        Objects.requireNonNull(tripId, "tripId");
        if (feed < 0 || feed > MAX_FEED) {
            throw new IllegalArgumentException("feed number must be 0 to 65535: " + feed);
        }
        if (vehicleId.isEmpty()) {
            throw new IllegalArgumentException("a ping needs a vehicle id");
        }
        checkId("vehicle id", vehicleId);
        checkId("route id", routeId);
        checkId("trip id", tripId);
        if (timestampMillis < 0 || receivedAtMillis < 0) {
            throw new IllegalArgumentException("times must not be before 1970");
        }
        if (latitudeE6 < -90_000_000 || latitudeE6 > 90_000_000 || longitudeE6 < -180_000_000
                || longitudeE6 > 180_000_000) {
            throw new IllegalArgumentException("position out of range");
        }
        if (bearingCentidegrees != NONE && (bearingCentidegrees < 0 || bearingCentidegrees >= 36_000)) {
            throw new IllegalArgumentException("bearing out of range: " + bearingCentidegrees);
        }
        if (speedCmPerSecond != NONE && (speedCmPerSecond < 0 || speedCmPerSecond > MAX_SPEED)) {
            throw new IllegalArgumentException("speed out of range: " + speedCmPerSecond);
        }
    }

    /**
     * A ping from a feed's own units: degrees, degrees clockwise from north and metres per second, with
     * {@code NaN} for a missing bearing or speed. Speeds too large to store are capped.
     */
    public static Ping of(int feed, String vehicleId, long timestampMillis, double latitude, double longitude,
            double bearing, double speed, String routeId, String tripId, long receivedAtMillis,
            boolean timestampFromHeader) {
        int bearingCd = Double.isNaN(bearing) ? NONE : Math.floorMod(Math.round(bearing * 100), 36_000);
        int speedCm = Double.isNaN(speed) || speed < 0 ? NONE
                : (int) Math.min(MAX_SPEED, Math.round(speed * 100));
        return new Ping(feed, vehicleId, timestampMillis, (int) Math.round(latitude * 1e6),
                (int) Math.round(longitude * 1e6), bearingCd, speedCm, routeId, tripId, receivedAtMillis,
                timestampFromHeader);
    }

    public double latitude() {
        return latitudeE6 / 1e6;
    }

    public double longitude() {
        return longitudeE6 / 1e6;
    }

    public boolean hasRoute() {
        return !routeId.isEmpty();
    }

    private static void checkId(String what, String id) {
        if (id.getBytes(StandardCharsets.UTF_8).length > MAX_ID_BYTES) {
            throw new IllegalArgumentException(what + " is longer than " + MAX_ID_BYTES + " bytes");
        }
    }
}
