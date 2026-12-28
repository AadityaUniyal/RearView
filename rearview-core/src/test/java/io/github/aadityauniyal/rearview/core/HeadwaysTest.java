package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class HeadwaysTest {

    private static final Duration TWO_HOURS = Duration.ofHours(2);

    private static StopArrival arrival(String route, int direction, String stop, long minute, String vehicle) {
        return new StopArrival(1, route, direction, stop, 3, route + "-trip-" + vehicle, vehicle, minute * 60_000);
    }

    private static List<String> describe(List<Headway> headways) {
        return headways.stream().map(h -> h.routeId() + "/" + h.directionId() + "/" + h.stopId() + " "
                + h.seconds() / 60 + "m " + h.previousVehicle() + ">" + h.vehicle()).toList();
    }

    @Test
    void consecutiveArrivalsPerRouteDirectionAndStop() {
        List<StopArrival> arrivals = List.of(
                arrival("R", 0, "A", 20, "c"), arrival("R", 0, "A", 0, "a"), arrival("R", 0, "A", 8, "b"),
                arrival("R", 1, "A", 5, "x"), arrival("R", 1, "A", 15, "y"),
                arrival("R", 0, "B", 3, "a"), arrival("Q", 0, "A", 4, "q"), arrival("Q", 0, "A", 9, "r"));
        assertEquals(List.of("Q/0/A 5m q>r", "R/0/A 8m a>b", "R/0/A 12m b>c", "R/1/A 10m x>y"),
                describe(Headways.of(arrivals, TWO_HOURS)));
    }

    @Test
    void bunchedBusesGiveAZeroHeadwayAndRepeatsCountOnce() {
        StopArrival a = arrival("R", 0, "A", 0, "a");
        List<StopArrival> arrivals = List.of(a, a, arrival("R", 0, "A", 0, "b"), arrival("R", 0, "A", 10, "c"));
        assertEquals(List.of("R/0/A 0m a>b", "R/0/A 10m b>c"), describe(Headways.of(arrivals, TWO_HOURS)));
    }

    @Test
    void theNightIsABreakNotAHeadway() {
        List<StopArrival> arrivals = List.of(arrival("R", 0, "A", 22 * 60, "a"), arrival("R", 0, "A", 30 * 60, "b"),
                arrival("R", 0, "A", 30 * 60 + 90, "c"), arrival("R", 0, "A", 30 * 60 + 210, "d"));
        // 90 minutes is a long wait, but under the two-hour limit, so it counts; eight hours does not.
        assertEquals(List.of("R/0/A 90m b>c", "R/0/A 120m c>d"), describe(Headways.of(arrivals, TWO_HOURS)));
        assertThrows(IllegalArgumentException.class, () -> Headways.of(arrivals, Duration.ZERO));
    }

    @Test
    void secondsAreRounded() {
        Headway h = new Headway(1, "R", 0, "A", 0, 89_500, "a", "b");
        assertEquals(90, h.seconds());
        assertThrows(IllegalArgumentException.class, () -> new Headway(1, "R", 0, "A", 10, 9, "a", "b"));
    }
}
