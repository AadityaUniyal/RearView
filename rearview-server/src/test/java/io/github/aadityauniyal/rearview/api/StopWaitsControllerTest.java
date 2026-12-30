package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StopWaitsControllerTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final int FEED = 7;
    private static final String PATH = "/api/cities/test-city/stops/S2/waits";

    @LocalServerPort
    int port;

    @Autowired
    Cities cities;

    private Api api;
    private MemoryReliabilityStore store;

    @BeforeEach
    void serveACity() {
        api = new Api(port);
        store = new MemoryReliabilityStore();
        StaticGtfs gtfs = TimetableControllerTest.city().withTimezone(DELHI);
        cities.add(new City("test-city", "Test City", FEED, () -> gtfs, new MemoryPingStore(), store,
                new LatestPositions(FEED)));
    }

    @AfterEach
    void stopServingIt() {
        cities.remove("test-city");
    }

    private static long delhi(String localTime) {
        return LocalDateTime.parse(localTime).atZone(DELHI).toInstant().toEpochMilli();
    }

    private static WaitStats headways(long... seconds) {
        WaitStats stats = WaitStats.EMPTY;
        for (long s : seconds) {
            stats = stats.plus(s);
        }
        return stats;
    }

    private static HourlySummary hour(int direction, String localStart, int arrivals, WaitStats actual) {
        return new HourlySummary(FEED, "R2", direction, "S2", delhi(localStart), arrivals, actual, Optional.empty());
    }

    private void finish(String localStart, HourlySummary... summaries) throws IOException {
        store.finishHour(FEED, delhi(localStart), List.of(), List.of(summaries));
    }

    /** Route 2 at S2, heading to S3 (direction 0): three Mondays at 08:00, and a Saturday and a Tuesday evening. */
    private void someHours() throws IOException {
        finish("2026-12-07T08:00", hour(0, "2026-12-07T08:00", 5, headways(600, 600, 600, 600)));
        finish("2026-12-14T08:00", hour(0, "2026-12-14T08:00", 5, headways(300, 900, 300, 900)));
        finish("2026-12-19T08:00", hour(0, "2026-12-19T08:00", 2, headways(60)));
        finish("2026-12-21T08:00", hour(0, "2026-12-21T08:00", 3, headways(1200, 1200)));
        finish("2026-12-22T21:00", hour(0, "2026-12-22T21:00", 2, headways(1800)));
    }

    @Test
    void poolsEveryMatchingHourForEachRouteAndDirection() throws IOException {
        someHours();
        Api.Answer answer = api.get(PATH + "?hour=8&day=weekday");
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals("Asia/Kolkata", body.get("timezone").asString());
        assertEquals(8, body.get("hour").asInt());
        assertEquals("weekday", body.get("day").asString());
        assertEquals(4, body.get("weeks").asInt());
        assertEquals(Instant.ofEpochMilli(delhi("2026-12-22T22:00")).toString(), body.get("to").asString());

        JsonNode routes = body.get("routes");
        assertEquals(2, routes.size());
        assertEquals("R2", routes.get(0).get("id").asString());
        assertEquals("2", routes.get(0).get("name").asString());
        JsonNode toS3 = routes.get(0).get("lines").get(0);
        assertEquals(0, toS3.get("directionId").asInt());
        assertEquals("To S3", toS3.get("headsign").asString());
        // All 10 headways of the three Mondays pooled: 6,120,000 / (2 * 7,200), as the heatmap's cell gives.
        assertEquals(425.0, toS3.get("averageWaitSeconds").asDouble(), 1e-9);
        assertEquals(3, toS3.get("hours").asInt(), "the Saturday and the evening do not count");
        assertEquals(13, toS3.get("arrivals").asInt());

        JsonNode toS1 = routes.get(0).get("lines").get(1);
        assertEquals("To S1", toS1.get("headsign").asString());
        assertTrue(toS1.get("averageWaitSeconds").isNull(), "nothing measured that way");
        assertEquals(0, toS1.get("hours").asInt());

        JsonNode ten = routes.get(1);
        assertEquals("R10", ten.get("id").asString());
        assertEquals("Loop", ten.get("lines").get(0).get("headsign").asString());
        assertTrue(ten.get("lines").get(0).get("averageWaitSeconds").isNull());
    }

    @Test
    void weekendsAndOtherHoursAreTheirOwn() throws IOException {
        someHours();
        JsonNode weekend = api.get(PATH + "?hour=8&day=weekend").json().get("routes").get(0).get("lines").get(0);
        assertEquals(30.0, weekend.get("averageWaitSeconds").asDouble(), 1e-9);
        assertEquals(1, weekend.get("hours").asInt());
        JsonNode evening = api.get(PATH + "?hour=21&day=weekday").json().get("routes").get(0).get("lines").get(0);
        assertEquals(900.0, evening.get("averageWaitSeconds").asDouble(), 1e-9);
    }

    @Test
    void beforeAnyHourIsFinishedEveryLineIsThereWithNoWait() {
        JsonNode body = api.get(PATH + "?hour=8&day=weekday").json();
        assertTrue(body.get("from").isNull());
        assertTrue(body.get("to").isNull());
        JsonNode line = body.get("routes").get(0).get("lines").get(0);
        assertEquals("To S3", line.get("headsign").asString());
        assertTrue(line.get("averageWaitSeconds").isNull());
    }

    @Test
    void refusesOddQuestionsAndUnknownStops() {
        assertEquals(400, api.get(PATH + "?hour=24&day=weekday").status());
        assertEquals(400, api.get(PATH + "?hour=-1&day=weekday").status());
        Api.Answer holiday = api.get(PATH + "?hour=8&day=holiday");
        assertEquals(400, holiday.status());
        assertEquals("day must be weekday or weekend", holiday.json().get("error").asString());
        assertEquals(400, api.get(PATH + "?hour=8&day=weekday&weeks=27").status());
        assertEquals(400, api.get(PATH + "?day=weekday").status(), "the hour is needed");
        Api.Answer unknown = api.get("/api/cities/test-city/stops/S99/waits?hour=8&day=weekday");
        assertEquals(404, unknown.status());
        assertEquals("no such stop", unknown.json().get("error").asString());
        assertEquals(404, api.get("/api/cities/atlantis/stops/S2/waits?hour=8&day=weekday").status());
    }

    @Test
    void withNoHeadingHereEachMeasuredDirectionGetsALine() {
        StopWaitsController.Pool none = new StopWaitsController.Pool();
        none.hours = 2;
        none.arrivals = 4;
        none.actual = headways(600);
        StopWaitsController.Pool zero = new StopWaitsController.Pool();
        List<StopWaitsController.LineView> lines = StopWaitsController.lines(List.of(),
                new TreeMap<>(StopWaitsController.pools(List.of(), DELHI, 8, StopWaitsController.Day.WEEKDAY)));
        assertTrue(lines.isEmpty(), "nothing measured and no heading: no line");
        Map<Integer, StopWaitsController.Pool> pools = new TreeMap<>((a, b) -> Integer.compare(a < 0 ? 2 : a,
                b < 0 ? 2 : b));
        pools.put(-1, none);
        pools.put(0, zero);
        lines = StopWaitsController.lines(List.of(), pools);
        assertEquals(2, lines.size());
        assertEquals(0, lines.get(0).directionId());
        assertNull(lines.get(0).averageWaitSeconds(), "hours with no two buses");
        assertNull(lines.get(1).directionId());
        assertEquals("", lines.get(1).headsign());
        assertEquals(300.0, lines.get(1).averageWaitSeconds(), 1e-9);
    }
}
