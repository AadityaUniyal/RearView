package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TimetableIndexTest {

    @Test
    void boundsHoldEveryStopATripCallsAt() {
        // The test city's stops lie at 28.6 + i / 1000, so these are as near as doubles get.
        TimetableIndex.Bounds bounds = new TimetableIndex(TimetableControllerTest.city()).bounds().orElseThrow();
        assertEquals(77.2, bounds.west(), 1e-9);
        assertEquals(28.601, bounds.south(), 1e-9);
        assertEquals(77.2, bounds.east(), 1e-9);
        assertEquals(28.603, bounds.north(), 1e-9);
    }

    @Test
    void boundsLeaveOutStopsNoTripUses() {
        StaticGtfs full = TimetableControllerTest.city();
        Map<String, Stop> stops = new HashMap<>(full.stops());
        stops.put("FAR", new Stop("FAR", "A depot in another state", 19.07, 72.88));
        StaticGtfs withDepot = new StaticGtfs(full.routes(), stops, full.trips(), full.stopTimes(), Map.of());
        assertEquals(new TimetableIndex(full).bounds(), new TimetableIndex(withDepot).bounds());
    }

    @Test
    void boundsSkipPlacesThatCannotBeReal() {
        List<Stop> stops = List.of(new Stop("a", "A", 28.5, 77.1), new Stop("b", "B", 28.7, 77.3),
                new Stop("zero", "Never placed", 0, 0), new Stop("off", "Off the globe", 128.5, 77.2),
                new Stop("nan", "Unreadable", Double.NaN, 77.2), new Stop("west", "Too far west", 28.6, -200));
        assertEquals(Optional.of(new TimetableIndex.Bounds(77.1, 28.5, 77.3, 28.7)), TimetableIndex.boundsOf(stops));
    }

    @Test
    void noPlacedStopMeansNoBounds() {
        assertEquals(Optional.empty(), TimetableIndex.boundsOf(List.of()));
        assertEquals(Optional.empty(), TimetableIndex.boundsOf(List.of(new Stop("zero", "Z", 0, 0))));
        StaticGtfs full = TimetableControllerTest.city();
        StaticGtfs noTrips = new StaticGtfs(full.routes(), full.stops(), Map.of(), Map.of(), Map.of());
        assertEquals(Optional.empty(), new TimetableIndex(noTrips).bounds());
    }
}
