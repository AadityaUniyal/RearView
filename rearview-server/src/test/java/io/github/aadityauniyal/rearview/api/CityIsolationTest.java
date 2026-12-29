package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.core.SedimentPingStore;
import io.github.aadityauniyal.rearview.core.SedimentReliabilityStore;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.SyncMode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

/**
 * Two cities in one Sediment engine, as on a real server, whose route, stop and vehicle ids are all the same: every
 * endpoint must answer for one city with that city's data only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CityIsolationTest {

    /** The only public endpoints that are not about one city; admin endpoints are guarded instead. */
    private static final Set<String> SERVER_WIDE = Set.of("/api/cities", "/api/health", "/api/engine/stats",
            "/error");

    private static final int DELHI_FEED = 21;
    private static final int MUMBAI_FEED = 22;

    @LocalServerPort
    int port;

    @Autowired
    Cities cities;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @TempDir
    Path directory;

    private Sediment engine;
    private Api api;
    private final Instant now = Instant.now();

    @BeforeEach
    void serveTwoCitiesFromOneEngine() throws IOException {
        api = new Api(port);
        engine = Sediment.open(directory, Options.defaults().withSyncMode(SyncMode.NONE));
        PingStore store = new SedimentPingStore(engine);
        ReliabilityStore reliability = new SedimentReliabilityStore(engine);

        StaticGtfs delhi = TimetableControllerTest.city().withTimezone(ZoneId.of("Asia/Kolkata"));
        StaticGtfs full = TimetableControllerTest.city();
        StaticGtfs mumbai = new StaticGtfs(Map.of("R2", full.routes().get("R2")), full.stops(), full.trips(),
                full.stopTimes(), Map.of());

        LatestPositions delhiLive = new LatestPositions(DELHI_FEED);
        LatestPositions mumbaiLive = new LatestPositions(MUMBAI_FEED);
        cities.add(new City("delhi", "Delhi", DELHI_FEED, () -> delhi, delhiLive.watching(store), reliability,
                delhiLive, new City.Credit("Delhi publisher", "Shared under its open data licence.")));
        cities.add(new City("mumbai", "Mumbai", MUMBAI_FEED, () -> mumbai, mumbaiLive.watching(store), reliability,
                mumbaiLive));

        // The same bus, route and trip names in both cities, in different places.
        cities.find("delhi").orElseThrow().pings().write(List.of(ping(DELHI_FEED, 28_610_000)));
        cities.find("mumbai").orElseThrow().pings().write(List.of(ping(MUMBAI_FEED, 19_070_000)));

        // The same route and stop in both cities, with different hours finished.
        long delhiHour = HourlySummary.hourOf(now.toEpochMilli()) - 2 * HourlySummary.HOUR_MILLIS;
        long mumbaiHour = delhiHour - HourlySummary.HOUR_MILLIS;
        reliability.finishHour(DELHI_FEED, delhiHour, List.of(), List.of(summary(DELHI_FEED, delhiHour, 5)));
        reliability.finishHour(MUMBAI_FEED, mumbaiHour, List.of(), List.of(summary(MUMBAI_FEED, mumbaiHour, 9)));
    }

    @AfterEach
    void stopServingThem() throws IOException {
        cities.remove("delhi");
        cities.remove("mumbai");
        engine.close();
    }

    private Ping ping(int feed, int latitudeE6) {
        long time = now.toEpochMilli() - 10_000;
        return new Ping(feed, "BUS-1", time, latitudeE6, 77_000_000, Ping.NONE, Ping.NONE, "R2", "2-a", time,
                false);
    }

    private static HourlySummary summary(int feed, long hour, int arrivals) {
        return new HourlySummary(feed, "R2", 0, "S2", hour, arrivals, WaitStats.EMPTY.plus(600).plus(600),
                Optional.empty());
    }

    private String track(String city) {
        return "/api/cities/" + city + "/vehicles/BUS-1/track?from=" + now.minusSeconds(3600) + "&to=" + now;
    }

    @Test
    void listsEachCityOnce() {
        JsonNode list = api.get("/api/cities").json().get("cities");
        List<String> slugs = new ArrayList<>();
        list.forEach(city -> slugs.add(city.get("slug").asString()));
        assertTrue(slugs.indexOf("delhi") >= 0 && slugs.indexOf("delhi") < slugs.indexOf("mumbai"), slugs.toString());
        JsonNode delhi = list.get(slugs.indexOf("delhi"));
        assertEquals("Delhi", delhi.get("name").asString());
        assertEquals("Asia/Kolkata", delhi.get("timezone").asString());
        assertEquals(4, delhi.get("routes").asInt());
        assertEquals("Delhi publisher", delhi.get("publisher").asString());
        assertEquals("Shared under its open data licence.", delhi.get("licenceNote").asString());
        JsonNode bounds = delhi.get("bounds");
        assertEquals(77.2, bounds.get("west").asDouble(), 1e-9);
        assertEquals(28.601, bounds.get("south").asDouble(), 1e-9);
        assertEquals(77.2, bounds.get("east").asDouble(), 1e-9);
        assertEquals(28.603, bounds.get("north").asDouble(), 1e-9);
        JsonNode mumbai = list.get(slugs.indexOf("mumbai"));
        assertEquals("UTC", mumbai.get("timezone").asString(), "a timetable that names no zone counts in UTC");
        assertEquals(1, mumbai.get("routes").asInt());
        assertEquals("", mumbai.get("publisher").asString(), "a city with no one to credit says so with nothing");
    }

    @Test
    void eachCityHasItsOwnTimetable() {
        assertEquals(4, api.get("/api/cities/delhi/routes").json().get("routes").size());
        assertEquals(1, api.get("/api/cities/mumbai/routes").json().get("routes").size());
        assertEquals(404, api.get("/api/cities/mumbai/routes/R10/stops").status());
        assertEquals(200, api.get("/api/cities/delhi/routes/R10/stops").status());
    }

    @Test
    void aBusOfTheSameNameIsTrackedOnlyInItsOwnCity() {
        JsonNode delhi = api.get(track("delhi")).json().get("points");
        JsonNode mumbai = api.get(track("mumbai")).json().get("points");
        assertEquals(1, delhi.size());
        assertEquals(1, mumbai.size());
        assertEquals(28.61, delhi.get(0).get("latitude").asDouble(), 1e-9);
        assertEquals(19.07, mumbai.get(0).get("latitude").asDouble(), 1e-9);
    }

    @Test
    void eachCitySeesOnlyItsOwnBusesLive() {
        JsonNode delhi = api.get("/api/cities/delhi/live").json().get("vehicles");
        JsonNode mumbai = api.get("/api/cities/mumbai/live").json().get("vehicles");
        assertEquals(1, delhi.size());
        assertEquals(1, mumbai.size());
        assertEquals(28.61, delhi.get(0).get("latitude").asDouble(), 1e-9);
        assertEquals(19.07, mumbai.get(0).get("latitude").asDouble(), 1e-9);
    }

    @Test
    void eachCitysWaitsComeFromItsOwnHours() {
        JsonNode delhi = api.get("/api/cities/delhi/routes/R2/stops/S2/reliability").json();
        JsonNode mumbai = api.get("/api/cities/mumbai/routes/R2/stops/S2/reliability").json();
        assertEquals(5, delhi.get("directions").get(0).get("cells").get(0).get("arrivals").asInt());
        assertEquals(9, mumbai.get("directions").get(0).get("cells").get(0).get("arrivals").asInt());
        assertNotEquals(delhi.get("to").asString(), mumbai.get("to").asString(), "each city has its own watermark");
    }

    @Test
    void everyEndpointIsAboutOneCityOrTheWholeServer() {
        Set<String> patterns = new TreeSet<>();
        mappings.getHandlerMethods().keySet().forEach(info -> patterns.addAll(info.getPatternValues()));
        assertTrue(patterns.contains("/api/cities/{city}/live"), patterns.toString());
        for (String pattern : patterns) {
            assertTrue(pattern.startsWith("/api/cities/{city}/") || pattern.startsWith("/api/admin/")
                    || SERVER_WIDE.contains(pattern),
                    pattern + " is neither about one city, nor for admins, nor listed as server-wide");
        }
    }
}
