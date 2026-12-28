package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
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
class LiveControllerTest {

    private static final int FEED = 7;

    @LocalServerPort
    int port;

    @Autowired
    Cities cities;

    private Api api;
    private PingStore pings;

    @BeforeEach
    void serveACity() {
        api = new Api(port);
        StaticGtfs gtfs = TimetableControllerTest.city();
        LatestPositions live = new LatestPositions(FEED);
        pings = live.watching(new MemoryPingStore());
        cities.add(new City("test-city", "Test City", FEED, () -> gtfs, pings, new MemoryReliabilityStore(), live));
    }

    @AfterEach
    void stopServingIt() {
        cities.remove("test-city");
    }

    /** A ping measured {@code secondsAgo} before now; negative is a clock running ahead. */
    private static Ping ping(String vehicle, long secondsAgo, String route) {
        long time = Instant.now().toEpochMilli() - secondsAgo * 1000;
        return new Ping(FEED, vehicle, time, 28_612_345, 77_209_876, route.isEmpty() ? Ping.NONE : 18_000, 550,
                route, route.isEmpty() ? "" : route + "-trip", time, false);
    }

    private void stored() throws IOException {
        pings.write(List.of(ping("BUS-2", 10, "R2"), ping("BUS-1", 240, "R10"), ping("BUS-3", 360, "R2"),
                ping("BUS-4", -30, "R2"), ping("BUS-5", 20, "")));
    }

    private static List<String> ids(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.get("vehicles").forEach(v -> out.add(v.get("vehicleId").asString()));
        return out;
    }

    @Test
    void showsEachBusThatReportedInTheLastFiveMinutes() throws IOException {
        stored();
        Api.Answer answer = api.get("/api/cities/test-city/live");
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals(300, body.get("maxAgeSeconds").asLong());
        assertTrue(body.get("routeId").isNull());
        assertEquals(List.of("BUS-1", "BUS-2", "BUS-4", "BUS-5"), ids(body), "BUS-3 is six minutes old");

        JsonNode bus1 = body.get("vehicles").get(0);
        long age = bus1.get("ageSeconds").asLong();
        assertTrue(age >= 239 && age <= 245, "age " + age);
        assertEquals(28.612345, bus1.get("latitude").asDouble(), 1e-9);
        assertEquals(180.0, bus1.get("bearing").asDouble(), 1e-9);
        assertEquals(5.5, bus1.get("speed").asDouble(), 1e-9);
        assertEquals("R10", bus1.get("routeId").asString());
        assertEquals("R10-trip", bus1.get("tripId").asString());

        assertEquals(0, body.get("vehicles").get(2).get("ageSeconds").asLong(), "a clock ahead is not negative");
        JsonNode bare = body.get("vehicles").get(3);
        assertTrue(bare.get("routeId").isNull());
        assertTrue(bare.get("tripId").isNull());
        assertTrue(bare.get("bearing").isNull());
    }

    @Test
    void showsOnlyTheLatestPositionOfABus() throws IOException {
        pings.write(List.of(ping("BUS-1", 60, "R2")));
        pings.write(List.of(ping("BUS-1", 30, "R10")));
        JsonNode body = api.get("/api/cities/test-city/live").json();
        assertEquals(List.of("BUS-1"), ids(body));
        assertEquals("R10", body.get("vehicles").get(0).get("routeId").asString());
    }

    @Test
    void canShowOneRoute() throws IOException {
        stored();
        JsonNode body = api.get("/api/cities/test-city/live?route=R2").json();
        assertEquals("R2", body.get("routeId").asString());
        assertEquals(List.of("BUS-2", "BUS-4"), ids(body));
    }

    @Test
    void anotherCitysBusesAreNotShown() throws IOException {
        StaticGtfs gtfs = TimetableControllerTest.city();
        LatestPositions otherLive = new LatestPositions(FEED + 1);
        cities.add(new City("other-city", "Other City", FEED + 1, () -> gtfs, new MemoryPingStore(),
                new MemoryReliabilityStore(), otherLive));
        try {
            otherLive.add(List.of(new Ping(FEED + 1, "THEIRS", Instant.now().toEpochMilli(), 0, 0, Ping.NONE,
                    Ping.NONE, "R2", "", Instant.now().toEpochMilli(), false)));
            stored();
            assertTrue(!ids(api.get("/api/cities/test-city/live").json()).contains("THEIRS"));
            assertEquals(List.of("THEIRS"), ids(api.get("/api/cities/other-city/live").json()));
        } finally {
            cities.remove("other-city");
        }
    }

    @Test
    void refusesWhatItCannotAnswer() {
        Api.Answer city = api.get("/api/cities/atlantis/live");
        assertEquals(404, city.status());
        assertEquals("no such city", city.json().get("error").asString());
        Api.Answer route = api.get("/api/cities/test-city/live?route=R99");
        assertEquals(404, route.status());
        assertEquals("no such route", route.json().get("error").asString());
        assertEquals(0, api.get("/api/cities/test-city/live").json().get("vehicles").size());
    }
}
