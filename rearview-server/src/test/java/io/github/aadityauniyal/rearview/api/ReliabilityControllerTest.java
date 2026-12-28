package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReliabilityControllerTest {

    private static final ZoneId DELHI = ZoneId.of("Asia/Kolkata");
    private static final int FEED = 7;
    private static final String PATH = "/api/cities/test-city/routes/R2/stops/S2/reliability";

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

    private static HourlySummary hour(String stop, int direction, String localStart, int arrivals, WaitStats actual,
            WaitStats scheduled) {
        return new HourlySummary(FEED, "R2", direction, stop, delhi(localStart), arrivals, actual,
                Optional.ofNullable(scheduled));
    }

    private void finish(String localStart, HourlySummary... summaries) throws IOException {
        store.finishHour(FEED, delhi(localStart), List.of(), List.of(summaries));
    }

    /**
     * Three Mondays at 08:00 in Delhi at stop S2, direction 0: a steady week, a bunched one and one with half the
     * buses and no timetable. Also direction 1 the same hours, one hour with no direction, and another stop.
     */
    private void threeMondays() throws IOException {
        WaitStats plan = headways(600, 600, 600, 600);
        finish("2026-12-07T08:00", hour("S2", 0, "2026-12-07T08:00", 5, headways(600, 600, 600, 600), plan),
                hour("S2", 1, "2026-12-07T08:00", 2, headways(900), null),
                hour("S1", 0, "2026-12-07T08:00", 9, headways(60, 60), plan));
        finish("2026-12-08T21:00", hour("S2", -1, "2026-12-08T21:00", 2, headways(1800), null));
        finish("2026-12-14T08:00", hour("S2", 0, "2026-12-14T08:00", 5, headways(300, 900, 300, 900), plan));
        finish("2026-12-21T08:00", hour("S2", 0, "2026-12-21T08:00", 3, headways(1200, 1200), null));
    }

    @Test
    void poolsEveryWeeksHeadwaysIntoEachWeekdayAndHour() throws IOException {
        threeMondays();
        Api.Answer answer = api.get(PATH);
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals("Asia/Kolkata", body.get("timezone").asString());
        assertEquals(4, body.get("weeks").asInt());
        assertEquals(Instant.ofEpochMilli(delhi("2026-12-21T09:00")).toString(), body.get("to").asString());
        assertEquals(Instant.ofEpochMilli(delhi("2026-11-23T09:00")).toString(), body.get("from").asString());

        JsonNode directions = body.get("directions");
        assertEquals(3, directions.size());
        assertEquals(0, directions.get(0).get("directionId").asInt());
        assertEquals(1, directions.get(1).get("directionId").asInt());
        assertTrue(directions.get(2).get("directionId").isNull(), "no direction comes last");

        JsonNode monday = directions.get(0).get("cells");
        assertEquals(1, monday.size());
        JsonNode cell = monday.get(0);
        assertEquals("MONDAY", cell.get("weekday").asString());
        assertEquals(8, cell.get("hour").asInt(), "the hour is local, not UTC");
        assertEquals(3, cell.get("hours").asInt());
        assertEquals(13, cell.get("arrivals").asInt());
        // All 10 headways pooled: 6,120,000 / (2 * 7,200).
        assertEquals(425.0, cell.get("averageWaitSeconds").asDouble(), 1e-9);
        assertEquals(300.0, cell.get("scheduledWaitSeconds").asDouble(), 1e-9);
        // Only the two weeks with a timetable: 3,240,000 / (2 * 4,800) = 337.5 against 300.
        assertEquals(37.5, cell.get("excessWaitSeconds").asDouble(), 1e-9);
        assertEquals(600.0, cell.get("worstWeekWaitSeconds").asDouble(), 1e-9);
        assertEquals(1200, cell.get("longestGapSeconds").asLong());

        JsonNode other = directions.get(1).get("cells").get(0);
        assertEquals(450.0, other.get("averageWaitSeconds").asDouble(), 1e-9);
        assertTrue(other.get("scheduledWaitSeconds").isNull());
        assertTrue(other.get("excessWaitSeconds").isNull());

        JsonNode none = directions.get(2).get("cells").get(0);
        assertEquals("TUESDAY", none.get("weekday").asString());
        assertEquals(21, none.get("hour").asInt());
    }

    @Test
    void poolsByWeightNotByAveragingWeeks() throws IOException {
        // A quiet week with one hour-long gap and a busy week of two-minute ones. Averaging the weeks' own waits
        // gives (1800 + 60) / 2 = 930, but a passenger arriving at a random moment more often lands in the long
        // gap: pooled, (3600^2 + 20 * 120^2) / (2 * (3600 + 20 * 120)) = 1104.
        finish("2026-12-14T08:00", hour("S2", 0, "2026-12-14T08:00", 2, headways(3600), null));
        finish("2026-12-21T08:00", hour("S2", 0, "2026-12-21T08:00", 21, headways(repeat(120, 20)), null));
        JsonNode cell = api.get(PATH).json().get("directions").get(0).get("cells").get(0);
        assertEquals(1104.0, cell.get("averageWaitSeconds").asDouble(), 1e-9);
        assertEquals(1800.0, cell.get("worstWeekWaitSeconds").asDouble(), 1e-9);
    }

    private static long[] repeat(long value, int times) {
        long[] out = new long[times];
        Arrays.fill(out, value);
        return out;
    }

    @Test
    void coversOnlyTheWeeksAskedFor() throws IOException {
        threeMondays();
        assertEquals(1, cell(api.get(PATH + "?weeks=1").json()).get("hours").asInt());
        assertEquals(2, cell(api.get(PATH + "?weeks=2").json()).get("hours").asInt());
        assertEquals(3, cell(api.get(PATH + "?weeks=26").json()).get("hours").asInt());
    }

    private static JsonNode cell(JsonNode body) {
        return body.get("directions").get(0).get("cells").get(0);
    }

    @Test
    void anotherStopsHoursAreNotMixedIn() throws IOException {
        threeMondays();
        JsonNode body = api.get("/api/cities/test-city/routes/R2/stops/S1/reliability").json();
        assertEquals(1, body.get("directions").size());
        assertEquals(9, cell(body).get("arrivals").asInt());
    }

    @Test
    void saysSoBeforeAnyHourIsFinished() {
        Api.Answer answer = api.get(PATH);
        assertEquals(200, answer.status());
        JsonNode body = answer.json();
        assertTrue(body.get("from").isNull());
        assertTrue(body.get("to").isNull());
        assertEquals(0, body.get("directions").size());
    }

    @Test
    void refusesWhatItCannotAnswer() {
        List<String[]> cases = new ArrayList<>();
        cases.add(new String[] {"/api/cities/atlantis/routes/R2/stops/S2/reliability", "404", "no such city"});
        cases.add(new String[] {"/api/cities/test-city/routes/R99/stops/S2/reliability", "404", "no such route"});
        cases.add(new String[] {"/api/cities/test-city/routes/R10/stops/S1/reliability", "404",
                "no such stop on this route"});
        cases.add(new String[] {"/api/cities/test-city/routes/R2/stops/S9/reliability", "404",
                "no such stop on this route"});
        cases.add(new String[] {PATH + "?weeks=0", "400", "weeks must be 1 to 26"});
        cases.add(new String[] {PATH + "?weeks=27", "400", "weeks must be 1 to 26"});
        cases.add(new String[] {PATH + "?weeks=abc", "400", "weeks is not valid"});
        for (String[] c : cases) {
            Api.Answer answer = api.get(c[0]);
            assertEquals(Integer.parseInt(c[1]), answer.status(), c[0]);
            assertEquals(c[2], answer.json().get("error").asString(), c[0]);
        }
    }
}
