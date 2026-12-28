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
class ReplayControllerTest {

    private static final int FEED = 9;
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
        cities.add(new City("replay-city", "Replay City", FEED, () -> gtfs, pings, new MemoryReliabilityStore(),
                new LatestPositions(FEED)));
    }

    @AfterEach
    void stopServingIt() {
        cities.remove("replay-city");
    }

    private static Ping ping(int feed, String vehicle, int secondsAfterT0, String route, String trip) {
        long time = T0.toEpochMilli() + secondsAfterT0 * 1000L;
        return new Ping(feed, vehicle, time, 28_600_000 + secondsAfterT0, 77_200_000, 9000, Ping.NONE, route, trip,
                time + 3000, false);
    }

    private static String replay(String route, Instant from, Instant to) {
        return "/api/cities/replay-city/routes/" + route + "/replay?from=" + from + "&to=" + to;
    }

    @Test
    void givesEachBusOnTheRouteItsPointsOldestFirst() throws IOException {
        pings.write(List.of(ping(FEED, "BUS-2", 0, "R2", "2-b"), ping(FEED, "BUS-1", 0, "R2", "2-a")));
        pings.write(List.of(ping(FEED, "BUS-2", 10, "R2", "2-b"), ping(FEED, "BUS-1", 10, "R2", "2-a"),
                ping(FEED, "BUS-3", 10, "R10", "10-a")));
        pings.write(List.of(ping(FEED, "BUS-1", 20, "R2", ""), ping(FEED, "BUS-1", 30, "R2", "2-a")));

        Api.Answer answer = api.get(replay("R2", T0, T0.plusSeconds(30)));
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals("R2", body.get("routeId").asString());
        assertEquals(T0.toString(), body.get("from").asString());
        assertFalse(body.get("truncated").asBoolean());
        JsonNode vehicles = body.get("vehicles");
        assertEquals(2, vehicles.size(), "only buses on this route: " + vehicles);
        assertEquals("BUS-1", vehicles.get(0).get("vehicleId").asString());
        JsonNode one = vehicles.get(0).get("points");
        assertEquals(3, one.size(), "from is in the span, to is not");
        assertEquals("2026-12-21T02:30:00Z", one.get(0).get("time").asString());
        assertEquals("2026-12-21T02:30:20Z", one.get(2).get("time").asString());
        assertEquals(28.6, one.get(0).get("latitude").asDouble(), 1e-9);
        assertEquals(77.2, one.get(0).get("longitude").asDouble(), 1e-9);
        assertEquals(90.0, one.get(0).get("bearing").asDouble(), 1e-9);
        assertEquals("2-a", one.get(0).get("tripId").asString());
        assertTrue(one.get(2).get("tripId").isNull(), "a ping that named no trip");
        assertEquals(2, vehicles.get(1).get("points").size());
    }

    @Test
    void anotherFeedsBusesOnARouteOfTheSameNameAreNotMixedIn() throws IOException {
        pings.write(List.of(ping(FEED + 1, "BUS-1", 0, "R2", "2-a")));
        assertEquals(0, api.get(replay("R2", T0, T0.plusSeconds(60))).json().get("vehicles").size());
    }

    @Test
    void anIdWithASpaceIsOneRoute() throws IOException {
        pings.write(List.of(ping(FEED, "BUS-1", 0, "night bus", "")));
        JsonNode body = api.get(replay("night%20bus", T0, T0.plusSeconds(1))).json();
        assertEquals("night bus", body.get("routeId").asString());
        assertEquals(1, body.get("vehicles").size());
    }

    @Test
    void saysWhenTheSpanHeldMoreThanOneAnswerGives() throws IOException {
        List<Ping> busy = new ArrayList<>();
        for (int s = 0; s < ReplayController.MAX_POINTS + 5; s++) {
            busy.add(ping(FEED, "BUS-" + (s % 4), s / 4, "R2", "2-a"));
        }
        pings.write(busy);
        JsonNode body = api.get(replay("R2", T0, T0.plusSeconds(10_800))).json();
        assertTrue(body.get("truncated").asBoolean());
        int points = 0;
        for (JsonNode vehicle : body.get("vehicles")) {
            points += vehicle.get("points").size();
        }
        assertEquals(ReplayController.MAX_POINTS, points);
    }

    @Test
    void refusesWhatItCannotAnswer() {
        Instant three = T0.plusSeconds(3 * 3600);
        String[][] cases = {
            {"/api/cities/atlantis/routes/R2/replay?from=" + T0 + "&to=" + three, "404", "no such city"},
            {replay("R99", T0, three), "404", "no such route"},
            {"/api/cities/replay-city/routes/R2/replay?to=" + three, "400", "from is needed"},
            {"/api/cities/replay-city/routes/R2/replay?from=08:00&to=" + three, "400",
                "from must be a time such as 2026-12-21T08:00:00Z"},
            {replay("R2", T0, T0), "400", "to must be after from"},
            {replay("R2", T0, three.plusMillis(1)), "400", "from and to must be at most 3 hours apart"},
            {replay("R2", Instant.ofEpochMilli(-1000), Instant.ofEpochMilli(1000)), "400",
                "from must not be before 1970"},
        };
        for (String[] c : cases) {
            Api.Answer answer = api.get(c[0]);
            assertEquals(Integer.parseInt(c[1]), answer.status(), c[0] + " " + answer.body());
            assertEquals(c[2], answer.json().get("error").asString(), c[0]);
        }
        assertEquals(200, api.get(replay("R2", T0, three)).status());
    }
}
