package io.github.aadityauniyal.rearview.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GeoTest {

    @Test
    void oneDegreeOfLatitudeIsAbout111Kilometres() {
        assertEquals(111_195, Geo.metres(28, 77, 29, 77), 5);
    }

    @Test
    void offsetsAndDistancesAgree() {
        double[] p = Geo.offset(28.61, 77.21, 300, 400);
        assertEquals(500, Geo.metres(28.61, 77.21, p[0], p[1]), 0.5);
    }

    @Test
    void bearingsPointTheRightWay() {
        assertEquals(0, Geo.bearing(28, 77, 29, 77), 1e-6);
        assertEquals(90, Geo.bearing(0, 77, 0, 78), 1e-6);
        assertEquals(180, Geo.bearing(29, 77, 28, 77), 1e-6);
        assertEquals(270, Geo.bearing(0, 78, 0, 77), 1e-6);
    }
}
