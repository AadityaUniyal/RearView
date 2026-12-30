package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TimetableControllerTest {

    @LocalServerPort
    int port;

    @Autowired
    Cities cities;

    private Api api;
    private final AtomicReference<StaticGtfs> timetable = new AtomicReference<>(city());

    /**
     * Routes named 10, 2 and 2A, and one with a space in its id. Route 2 runs S1 to S3 and back, and one short
     * working that stops at S2; its trips the other way give no direction.
     */
    static StaticGtfs city() {
        Map<String, Stop> stops = new HashMap<>();
        for (int i = 1; i <= 3; i++) {
            stops.put("S" + i, new Stop("S" + i, "Stop " + i, 28.6 + i / 1000.0, 77.2));
        }
        Map<String, Trip> trips = new HashMap<>();
        Map<String, List<StopTime>> times = new HashMap<>();
        add(trips, times, new Trip("2-a", "R2", "D", 0, "To S3"), "S1", "S2", "S3");
        add(trips, times, new Trip("2-b", "R2", "D", 0, "To S3"), "S1", "S2", "S3");
        add(trips, times, new Trip("2-c", "R2", "D", 0, "To S2"), "S1", "S2");
        add(trips, times, new Trip("2-d", "R2", "D", 9, "To S1"), "S3", "S2", "S1");
        add(trips, times, new Trip("10-a", "R10", "D", 1, "Loop"), "S2", "S3");
        Map<String, Route> routes = Map.of("R10", new Route("R10", "10", "Ten", 3), "R2", new Route("R2", "2",
                "Two", 3), "R2A", new Route("R2A", "2A", "", 3), "night bus", new Route("night bus", "", "Night", 3));
        return new StaticGtfs(routes, stops, trips, times, Map.of());
    }

    private static void add(Map<String, Trip> trips, Map<String, List<StopTime>> times, Trip trip, String... stops) {
        trips.put(trip.id(), trip);
        List<StopTime> list = new ArrayList<>();
        for (int i = 0; i < stops.length; i++) {
            list.add(new StopTime(stops[i], i + 1, 60 * i, 60 * i));
        }
        times.put(trip.id(), list);
    }

    @BeforeEach
    void serveACity() {
        api = new Api(port);
        cities.add(namedCity("test-city", "Test City", 7));
    }

    @AfterEach
    void stopServingIt() {
        cities.remove("test-city");
    }

    @Test
    void listsRoutesInTheOrderPeopleReadThem() {
        Api.Answer answer = api.get("/api/cities/test-city/routes");
        assertEquals(200, answer.status());
        JsonNode body = answer.json();
        assertEquals("test-city", body.get("city").asString());
        List<String> names = new ArrayList<>();
        body.get("routes").forEach(r -> names.add(r.get("name").asString()));
        assertEquals(List.of("2", "2A", "10", "Night"), names);
        JsonNode two = body.get("routes").get(0);
        assertEquals("R2", two.get("id").asString());
        assertEquals("Two", two.get("longName").asString());
        assertEquals(3, two.get("type").asInt());
    }

    @Test
    void givesEachDirectionsStopsFromItsCommonestPattern() {
        JsonNode body = api.get("/api/cities/test-city/routes/R2/stops").json();
        JsonNode directions = body.get("directions");
        assertEquals(2, directions.size(), body.toString());
        assertEquals(0, directions.get(0).get("directionId").asInt());
        assertEquals("To S3", directions.get(0).get("headsign").asString());
        assertEquals(List.of("S1", "S2", "S3"), ids(directions.get(0).get("stops")));
        assertTrue(directions.get(1).get("directionId").isNull(), "a direction the timetable does not give");
        assertEquals(List.of("S3", "S2", "S1"), ids(directions.get(1).get("stops")));
        JsonNode first = directions.get(0).get("stops").get(0);
        assertEquals("Stop 1", first.get("name").asString());
        assertEquals(28.601, first.get("latitude").asDouble(), 1e-9);
        assertEquals(0, api.get("/api/cities/test-city/routes/R2A/stops").json().get("directions").size());
        Api.Answer spaced = api.get("/api/cities/test-city/routes/night%20bus/stops");
        assertEquals(200, spaced.status(), "a route id with a space, URL-encoded");
        assertEquals("night bus", spaced.json().get("routeId").asString());
    }

    @Test
    void findsTheCitysStopsByName() {
        Api.Answer answer = api.get("/api/cities/test-city/stops?q=stop%202");
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals("test-city", body.get("city").asString());
        assertEquals("stop 2", body.get("query").asString());
        assertEquals(1, body.get("total").asInt());
        assertEquals(List.of("S2"), ids(body.get("stops")));
        assertEquals(28.602, body.get("stops").get(0).get("latitude").asDouble(), 1e-9);

        JsonNode all = api.get("/api/cities/test-city/stops?limit=2").json();
        assertEquals(3, all.get("total").asInt(), "no query: every stop, counted");
        assertEquals(List.of("S1", "S2"), ids(all.get("stops")));
    }

    @Test
    void listsTheRoutesAtAStopWithTheDirectionsThatCallThere() {
        Api.Answer answer = api.get("/api/cities/test-city/stops/S3/routes");
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals("S3", body.get("stop").get("id").asString());
        assertEquals("Stop 3", body.get("stop").get("name").asString());
        JsonNode routes = body.get("routes");
        assertEquals(List.of("R2", "R10"), ids(routes), "in the order people read route names");
        JsonNode two = routes.get(0);
        assertEquals("2", two.get("name").asString());
        assertEquals(2, two.get("headings").size());
        assertEquals(0, two.get("headings").get(0).get("directionId").asInt());
        assertEquals("To S3", two.get("headings").get(0).get("headsign").asString());
        assertTrue(two.get("headings").get(1).get("directionId").isNull());
        assertEquals("Loop", routes.get(1).get("headings").get(0).get("headsign").asString());
    }

    @Test
    void aStopOnlyShortWorkingsCallAtListsItsRouteWithNoHeadings() {
        StaticGtfs old = timetable.get();
        Map<String, Stop> stops = new HashMap<>(old.stops());
        stops.put("S4", new Stop("S4", "Stop 4", 28.604, 77.2));
        Map<String, Trip> trips = new HashMap<>(old.trips());
        Map<String, List<StopTime>> times = new HashMap<>(old.stopTimes());
        add(trips, times, new Trip("2-e", "R2", "D", 0, "To S4"), "S1", "S4");
        timetable.set(new StaticGtfs(old.routes(), stops, trips, times, Map.of()));
        JsonNode routes = api.get("/api/cities/test-city/stops/S4/routes").json().get("routes");
        assertEquals(List.of("R2"), ids(routes));
        assertEquals(0, routes.get(0).get("headings").size());
    }

    @Test
    void unknownAndUnusedStopsAreNotFound() {
        Api.Answer unknown = api.get("/api/cities/test-city/stops/S99/routes");
        assertEquals(404, unknown.status());
        assertEquals("no such stop", unknown.json().get("error").asString());
        StaticGtfs old = timetable.get();
        Map<String, Stop> stops = new HashMap<>(old.stops());
        stops.put("DEPOT", new Stop("DEPOT", "Depot", 28.7, 77.3));
        timetable.set(new StaticGtfs(old.routes(), stops, old.trips(), old.stopTimes(), Map.of()));
        assertEquals(404, api.get("/api/cities/test-city/stops/DEPOT/routes").status(), "no trip calls there");
        assertEquals(404, api.get("/api/cities/atlantis/stops/S1/routes").status());
    }

    @Test
    void stopSearchLeavesOutStopsNoTripUses() {
        StaticGtfs old = timetable.get();
        Map<String, Stop> stops = new HashMap<>(old.stops());
        stops.put("DEPOT", new Stop("DEPOT", "Stop depot", 28.7, 77.3));
        timetable.set(new StaticGtfs(old.routes(), stops, old.trips(), old.stopTimes(), Map.of()));
        JsonNode body = api.get("/api/cities/test-city/stops?q=stop").json();
        assertEquals(List.of("S1", "S2", "S3"), ids(body.get("stops")));
    }

    @Test
    void stopSearchRefusesLongQueriesAndOddLimits() {
        Api.Answer longQuery = api.get("/api/cities/test-city/stops?q=" + "a".repeat(101));
        assertEquals(400, longQuery.status());
        assertEquals("q is at most 100 characters", longQuery.json().get("error").asString());
        assertEquals(200, api.get("/api/cities/test-city/stops?q=" + "a".repeat(100)).status());
        assertEquals(400, api.get("/api/cities/test-city/stops?limit=0").status());
        assertEquals(400, api.get("/api/cities/test-city/stops?limit=101").status());
        assertEquals(400, api.get("/api/cities/test-city/stops?limit=many").status());
        assertEquals(404, api.get("/api/cities/atlantis/stops?q=a").status());
    }

    @Test
    void unknownCitiesAndRoutesAreNotFound() {
        Api.Answer city = api.get("/api/cities/atlantis/routes");
        assertEquals(404, city.status());
        assertEquals("no such city", city.json().get("error").asString());
        assertEquals(404, api.get("/api/cities/Test-City/routes").status(), "short names are lower case");
        Api.Answer route = api.get("/api/cities/test-city/routes/R99/stops");
        assertEquals(404, route.status());
        assertEquals("no such route", route.json().get("error").asString());
    }

    @Test
    void aReplacedTimetableIsServedAtOnce() {
        assertEquals(4, api.get("/api/cities/test-city/routes").json().get("routes").size());
        StaticGtfs old = timetable.get();
        timetable.set(new StaticGtfs(Map.of("R2", old.routes().get("R2")), old.stops(), old.trips(),
                old.stopTimes(), Map.of()));
        assertEquals(1, api.get("/api/cities/test-city/routes").json().get("routes").size());
    }

    @Test
    void anIdWithASlashStaysOneId() {
        StaticGtfs old = timetable.get();
        Map<String, Route> routes = new HashMap<>(old.routes());
        routes.put("534/A", new Route("534/A", "534A", "", 3));
        Map<String, Trip> trips = new HashMap<>(old.trips());
        Map<String, List<StopTime>> times = new HashMap<>(old.stopTimes());
        add(trips, times, new Trip("534-a", "534/A", "D", 0, "To S2"), "S1", "S2");
        timetable.set(new StaticGtfs(routes, old.stops(), trips, times, Map.of()));

        Api.Answer answer = api.get("/api/cities/test-city/routes/534%2FA/stops");
        assertEquals(200, answer.status(), answer.body());
        assertEquals("534/A", answer.json().get("routeId").asString());
        assertEquals(List.of("S1", "S2"), ids(answer.json().get("directions").get(0).get("stops")));
        assertEquals(404, api.get("/api/cities/test-city/routes/534/A/stops").status(), "a bare slash splits");
        Api.Answer unknown = api.get("/api/cities/test-city/routes/no%2Fsuch/stops");
        assertEquals(404, unknown.status());
        assertEquals("no such route", unknown.json().get("error").asString());
    }

    private City namedCity(String slug, String name, int feed) {
        return new City(slug, name, feed, timetable::get, new MemoryPingStore(), new MemoryReliabilityStore(),
                new LatestPositions(feed));
    }

    @Test
    void citiesNeedAWellFormedUniqueNameAndTheirOwnFeed() {
        assertThrows(IllegalArgumentException.class, () -> namedCity("Delhi", "Delhi", 1));
        assertThrows(IllegalArgumentException.class, () -> namedCity("del--hi", "Delhi", 1));
        assertThrows(IllegalArgumentException.class, () -> namedCity("delhi", " ", 1));
        assertThrows(IllegalArgumentException.class, () -> namedCity("delhi", "Delhi", 0xFFFF),
                "the server's own key range");
        assertThrows(IllegalArgumentException.class, () -> cities.add(namedCity("test-city", "Again", 8)));
        assertThrows(IllegalArgumentException.class, () -> cities.add(namedCity("other", "Other", 7)));
    }

    @Test
    void numbersInNamesSortByValue() {
        List<String> names = new ArrayList<>(List.of("10", "2", "100A", "2A", "021", "M-12", "M-9", "b", "A"));
        names.sort(TimetableIndex::natural);
        assertEquals(List.of("2", "2A", "10", "021", "100A", "A", "b", "M-9", "M-12"), names);
    }

    private static List<String> ids(JsonNode stops) {
        List<String> out = new ArrayList<>();
        stops.forEach(s -> out.add(s.get("id").asString()));
        return out;
    }
}
