package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class VehicleControllerTest {

    private static final int FEED = 7;
    private static final Instant T0 = Instant.parse("2026-12-21T02:30:00Z");

    @LocalServerPort
    int port;

    @Autowired
    Cities cities;

    private Api api;
    private MemoryPingStore pings;

    @BeforeEach
    void serveACity() {
        api = new Api(port);
        pings = new MemoryPingStore();
        StaticGtfs gtfs = TimetableControllerTest.city();
        cities.add(new City("test-city", "Test City", FEED, () -> gtfs, pings, new MemoryReliabilityStore(),
                new LatestPositions(FEED)));
    }

    @AfterEach
    void stopServingIt() {
        cities.remove("test-city");
    }

    private static Ping ping(int feed, String vehicle, int secondsAfterT0, int bearing, int speed, String route,
            String trip) {
        long time = T0.toEpochMilli() + secondsAfterT0 * 1000L;
        return new Ping(feed, vehicle, time, 28_612_345 + secondsAfterT0, 77_209_876, bearing, speed, route, trip,
                time + 4000, false);
    }

    private static String track(String vehicle, Instant from, Instant to) {
        return "/api/cities/test-city/vehicles/" + vehicle + "/track?from=" + from + "&to=" + to;
    }

    @Test
    void givesTheVehiclesPingsInTheSpanOldestFirst() throws IOException {
        pings.write(List.of(ping(FEED, "BUS-1", 0, 9050, 1234, "R2", "2-a"),
                ping(FEED, "BUS-1", 10, Ping.NONE, Ping.NONE, "", ""),
                ping(FEED, "BUS-1", 20, 0, 0, "R2", "2-a"),
                ping(FEED, "BUS-1", 30, 0, 0, "R2", "2-a"),
                ping(FEED, "BUS-2", 10, 0, 0, "R2", "2-b")));
        Api.Answer answer = api.get(track("BUS-1", T0, T0.plusSeconds(30)));
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals("BUS-1", body.get("vehicleId").asString());
        assertEquals(T0.toString(), body.get("from").asString());
        assertFalse(body.get("truncated").asBoolean());
        JsonNode points = body.get("points");
        assertEquals(3, points.size(), "from is in the span, to is not");

        JsonNode first = points.get(0);
        assertEquals("2026-12-21T02:30:00Z", first.get("time").asString());
        assertEquals("2026-12-21T02:30:04Z", first.get("receivedAt").asString());
        assertFalse(first.get("timeFromHeader").asBoolean());
        assertEquals(28.612345, first.get("latitude").asDouble(), 1e-9);
        assertEquals(77.209876, first.get("longitude").asDouble(), 1e-9);
        assertEquals(90.5, first.get("bearing").asDouble(), 1e-9);
        assertEquals(12.34, first.get("speed").asDouble(), 1e-9);
        assertEquals("R2", first.get("routeId").asString());
        assertEquals("2-a", first.get("tripId").asString());

        JsonNode bare = points.get(1);
        assertTrue(bare.get("bearing").isNull());
        assertTrue(bare.get("speed").isNull());
        assertTrue(bare.get("routeId").isNull(), "a vehicle that gave no trip has no route");
        assertTrue(bare.get("tripId").isNull());
        assertEquals(0.0, points.get(2).get("bearing").asDouble(), "north is a bearing, not a missing one");
    }

    @Test
    void anotherFeedsVehicleOfTheSameNameIsNotMixedIn() throws IOException {
        pings.write(List.of(ping(FEED + 1, "BUS-1", 0, 0, 0, "R2", "2-a")));
        JsonNode body = api.get(track("BUS-1", T0, T0.plusSeconds(60))).json();
        assertEquals(0, body.get("points").size());
    }

    @Test
    void aVehicleWithNoPingsGivesNoPoints() {
        Api.Answer answer = api.get(track("nobody", T0, T0.plusSeconds(60)));
        assertEquals(200, answer.status());
        assertEquals(0, answer.json().get("points").size());
    }

    @Test
    void vehicleIdsAreTakenAsTheyAre() throws IOException {
        pings.write(List.of(ping(FEED, "DL 1PC 1234", 0, 0, 0, "", "")));
        JsonNode body = api.get(track("DL%201PC%201234", T0, T0.plusSeconds(1))).json();
        assertEquals("DL 1PC 1234", body.get("vehicleId").asString());
        assertEquals(1, body.get("points").size());
    }

    @Test
    void saysWhenTheSpanHeldMoreThanOneAnswerGives() throws IOException {
        List<Ping> day = new ArrayList<>();
        for (int s = 0; s < VehicleController.MAX_POINTS + 5; s++) {
            day.add(ping(FEED, "BUS-1", s, 0, 0, "R2", "2-a"));
        }
        pings.write(day);
        JsonNode body = api.get(track("BUS-1", T0, T0.plusSeconds(86_400))).json();
        assertTrue(body.get("truncated").asBoolean());
        JsonNode points = body.get("points");
        assertEquals(VehicleController.MAX_POINTS, points.size());
        assertEquals(T0.plusSeconds(VehicleController.MAX_POINTS - 1).toString(),
                points.get(points.size() - 1).get("time").asString(), "the earliest are given");
    }

    @Test
    void refusesWhatItCannotAnswer() {
        Instant day = T0.plusSeconds(86_400);
        String[][] cases = {
            {"/api/cities/atlantis/vehicles/BUS-1/track?from=" + T0 + "&to=" + day, "404", "no such city"},
            {"/api/cities/test-city/vehicles/BUS-1/track?to=" + day, "400", "from is needed"},
            {"/api/cities/test-city/vehicles/BUS-1/track?from=" + T0, "400", "to is needed"},
            {"/api/cities/test-city/vehicles/BUS-1/track?from=yesterday&to=" + day, "400",
                "from must be a time such as 2026-12-21T08:00:00Z"},
            {track("BUS-1", T0, T0), "400", "to must be after from"},
            {track("BUS-1", day, T0), "400", "to must be after from"},
            {track("BUS-1", T0, day.plusMillis(1)), "400", "from and to must be at most 24 hours apart"},
            {track("BUS-1", Instant.ofEpochMilli(-1000), Instant.ofEpochMilli(1000)), "400",
                "from must not be before 1970"},
            {track("x".repeat(Ping.MAX_ID_BYTES + 1), T0, day), "400", "vehicle id is too long"},
        };
        for (String[] c : cases) {
            Api.Answer answer = api.get(c[0]);
            assertEquals(Integer.parseInt(c[1]), answer.status(), c[0] + " " + answer.body());
            assertEquals(c[2], answer.json().get("error").asString(), c[0]);
        }
        assertEquals(200, api.get(track("x".repeat(Ping.MAX_ID_BYTES), T0, day)).status());
    }
}
