package io.github.aadityauniyal.rearview.sim;

/** Distances and bearings on a sphere, accurate enough within one city. */
public final class Geo {

    private static final double EARTH_RADIUS_METRES = 6_371_008.8;

    private Geo() {
    }

    /** Great-circle distance in metres. */
    public static double metres(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = p2 - p1;
        double dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_METRES * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Initial bearing from the first point to the second, in degrees clockwise from north. */
    public static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    /** The point a given distance east and north of another, in degrees. */
    public static double[] offset(double lat, double lon, double eastMetres, double northMetres) {
        double dLat = Math.toDegrees(northMetres / EARTH_RADIUS_METRES);
        double dLon = Math.toDegrees(eastMetres / (EARTH_RADIUS_METRES * Math.cos(Math.toRadians(lat))));
        return new double[] {lat + dLat, lon + dLon};
    }
}
