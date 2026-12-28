package io.github.aadityauniyal.rearview.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class SyntheticCityTest {

    @Test
    void buildsAConsistentTimetable() {
        StaticGtfs gtfs = SyntheticCity.generate(1, 28.61, 77.21, 3, 10, 15, 6, 8);
        assertEquals(3, gtfs.routes().size());
        assertEquals(30, gtfs.stops().size());
        // Two directions, departures every 15 minutes for two hours.
        assertEquals(3 * 2 * 8, gtfs.trips().size());
        for (String tripId : gtfs.trips().keySet()) {
            List<StopTime> times = gtfs.stopTimes(tripId);
            assertEquals(10, times.size());
            for (int i = 1; i < times.size(); i++) {
                StopTime previous = times.get(i - 1);
                StopTime time = times.get(i);
                assertTrue(time.arrivalSeconds() > previous.departureSeconds());
                Stop a = gtfs.stops().get(previous.stopId());
                Stop b = gtfs.stops().get(time.stopId());
                double metres = Geo.metres(a.latitude(), a.longitude(), b.latitude(), b.longitude());
                assertTrue(metres > 300 && metres < 800, "stop spacing " + metres);
            }
        }
    }

    @Test
    void sameSeedSameCity() {
        assertEquals(SyntheticCity.generate(4, 28.61, 77.21, 2, 5, 10, 6, 7),
                SyntheticCity.generate(4, 28.61, 77.21, 2, 5, 10, 6, 7));
    }

    @Test
    void refusesUnusableShapes() {
        assertThrows(IllegalArgumentException.class, () -> SyntheticCity.generate(1, 0, 0, 0, 5, 10, 6, 7));
        assertThrows(IllegalArgumentException.class, () -> SyntheticCity.generate(1, 0, 0, 1, 1, 10, 6, 7));
        assertThrows(IllegalArgumentException.class, () -> SyntheticCity.generate(1, 0, 0, 1, 5, 10, 8, 7));
    }
}
