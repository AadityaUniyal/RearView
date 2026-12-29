package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

/** Adding, editing, testing, pausing and removing feeds over HTTP, as a signed-in admin. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminFeedsControllerTest {

    private static final String PASSWORD = "correct horse battery";
    private static final String KEY = "s3cr3t-KEY-a1b2c3";
    private static final AtomicInteger RUNS = new AtomicInteger();

    @LocalServerPort
    int port;

    @Autowired
    AdminAccounts accounts;

    private Api api;
    private String token;
    private String suffix;
    private HttpServer publisher;
    private final List<String> queries = new CopyOnWriteArrayList<>();

    @BeforeEach
    void signIn() throws IOException {
        api = new Api(port);
        // The registry outlives one test, so each test names its own feeds and cities.
        suffix = RUNS.incrementAndGet() + "x" + System.nanoTime() % 100_000;
        String name = "feeds-test-" + suffix;
        accounts.create(name, PASSWORD.toCharArray());
        Api.Answer signedIn = api.send("POST", "/api/admin/session",
                "{\"name\":" + Api.quote(name) + ",\"password\":" + Api.quote(PASSWORD) + "}", null, null);
        assertEquals(200, signedIn.status(), signedIn.body());
        token = signedIn.json().get("token").asString();

        publisher = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        publisher.createContext("/vp.pb", exchange -> {
            queries.add(String.valueOf(exchange.getRequestURI().getRawQuery()));
            boolean keyed = String.valueOf(exchange.getRequestURI().getRawQuery()).equals("key=" + KEY);
            byte[] body = keyed ? LiveFeedRunnerTest.positions(Instant.now()) : new byte[0];
            exchange.sendResponseHeaders(keyed ? 200 : 403, body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        publisher.start();
    }

    @AfterEach
    void stopPublisher() {
        publisher.stop(0);
    }

    private String liveUrl() {
        return "http://127.0.0.1:" + publisher.getAddress().getPort() + "/vp.pb";
    }

    /** A feed request, with fields replaced or (given null) left out. */
    private String feed(String id, String slug, Object... changes) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("id", id);
        fields.put("slug", slug);
        fields.put("city", "Delhi");
        fields.put("agency", "Delhi buses");
        fields.put("staticGtfsUrl", "https://example.org/gtfs.zip");
        fields.put("liveUrl", liveUrl());
        fields.put("keyPlacement", "QUERY_PARAMETER");
        fields.put("keyName", "key");
        fields.put("pollIntervalSeconds", 10);
        fields.put("licenceNote", "credit the publisher");
        fields.put("key", KEY);
        for (int i = 0; i < changes.length; i += 2) {
            if (changes[i + 1] == null) {
                fields.remove((String) changes[i]);
            } else {
                fields.put((String) changes[i], changes[i + 1]);
            }
        }
        StringJoiner json = new StringJoiner(",", "{", "}");
        fields.forEach((name, value) -> json.add(Api.quote(name) + ":"
                + (value instanceof String text ? Api.quote(text) : String.valueOf(value))));
        return json.toString();
    }

    private Api.Answer send(String method, String path, String body) {
        return api.send(method, path, body, token, null);
    }

    @Test
    void aFeedIsAddedShownEditedPausedResumedAndRemovedWithoutItsKeyEverShown() {
        String id = "delhi-" + suffix;
        String slug = "delhi-" + suffix;
        List<Api.Answer> answers = new ArrayList<>();

        Api.Answer added = send("POST", "/api/admin/feeds", feed(id, slug));
        answers.add(added);
        assertEquals(201, added.status(), added.body());
        assertEquals("/api/admin/feeds/" + id, added.header("Location"));
        JsonNode view = added.json();
        assertEquals(id, view.get("id").asString());
        assertEquals(slug, view.get("slug").asString());
        assertTrue(view.get("number").asInt() >= 2);
        assertTrue(view.get("hasKey").asBoolean());
        assertEquals("ACTIVE", view.get("status").asString());
        assertEquals(10, view.get("pollIntervalSeconds").asInt());
        // This server has no store, so its feeds are kept but not polled.
        assertEquals("not polled", view.get("state").asString());

        Api.Answer one = send("GET", "/api/admin/feeds/" + id, null);
        answers.add(one);
        assertEquals(200, one.status());
        Api.Answer list = send("GET", "/api/admin/feeds", null);
        answers.add(list);
        boolean listed = false;
        for (JsonNode feed : list.json().get("feeds")) {
            listed |= feed.get("id").asString().equals(id);
        }
        assertTrue(listed, list.body());

        // An edit without a key keeps the stored one.
        Api.Answer edited = send("PUT", "/api/admin/feeds/" + id, feed(id, slug, "city", "New Delhi", "key", null,
                "pollIntervalSeconds", 30));
        answers.add(edited);
        assertEquals(200, edited.status(), edited.body());
        assertEquals("New Delhi", edited.json().get("city").asString());
        assertEquals(30, edited.json().get("pollIntervalSeconds").asInt());
        assertTrue(edited.json().get("hasKey").asBoolean());
        assertEquals(view.get("number").asInt(), edited.json().get("number").asInt());

        Api.Answer paused = send("POST", "/api/admin/feeds/" + id + "/pause", null);
        answers.add(paused);
        assertEquals("PAUSED", paused.json().get("status").asString());
        assertEquals("paused", paused.json().get("state").asString());
        Api.Answer resumed = send("POST", "/api/admin/feeds/" + id + "/resume", null);
        answers.add(resumed);
        assertEquals("ACTIVE", resumed.json().get("status").asString());

        Api.Answer removed = send("DELETE", "/api/admin/feeds/" + id, null);
        assertEquals(204, removed.status());
        assertEquals(404, send("GET", "/api/admin/feeds/" + id, null).status());

        for (Api.Answer answer : answers) {
            assertFalse(answer.body().contains(KEY), "the key was sent back: " + answer.body());
        }
    }

    @Test
    void aFeedsHealthReportSaysWhatItIsDoingAndIsEmptyWhileItIsNotPolled() {
        String id = "health-" + suffix;
        assertEquals(201, send("POST", "/api/admin/feeds", feed(id, "health-" + suffix)).status());

        Api.Answer health = send("GET", "/api/admin/feeds/" + id + "/health", null);
        assertEquals(200, health.status(), health.body());
        assertEquals(id, health.json().get("id").asString());
        // This server has no store, so nothing is polled and there is nothing to measure.
        assertEquals("not polled", health.json().get("state").asString());
        assertEquals(0, health.json().get("periods").size());

        Api.Answer missing = send("GET", "/api/admin/feeds/no-such-" + suffix + "/health", null);
        assertEquals(404, missing.status(), missing.body());
        assertEquals(401, api.send("GET", "/api/admin/feeds/" + id + "/health", null, null, null).status());
    }

    @Test
    void aFeedIsTestedBeforeAndAfterItIsSaved() {
        String id = "test-" + suffix;
        Api.Answer draft = send("POST", "/api/admin/feeds/test", feed(id, id));
        assertEquals(200, draft.status(), draft.body());
        assertTrue(draft.json().get("ok").asBoolean(), draft.body());
        assertEquals(1, draft.json().get("vehicles").asInt());
        assertEquals(1, draft.json().get("withTrip").asInt());

        Api.Answer wrongKey = send("POST", "/api/admin/feeds/test", feed(id, id, "key", "not-the-key"));
        assertFalse(wrongKey.json().get("ok").asBoolean());
        assertTrue(wrongKey.json().get("message").asString().endsWith("HTTP 403"), wrongKey.body());
        assertFalse(wrongKey.body().contains("not-the-key"), wrongKey.body());

        assertEquals(201, send("POST", "/api/admin/feeds", feed(id, id)).status());
        Api.Answer saved = send("POST", "/api/admin/feeds/" + id + "/test", null);
        assertTrue(saved.json().get("ok").asBoolean(), saved.body());
        assertFalse(saved.body().contains(KEY));
        // The publisher was sent the stored key each time the right key was tested.
        assertEquals(List.of("key=" + KEY, "key=not-the-key", "key=" + KEY), queries);
        assertEquals(404, send("POST", "/api/admin/feeds/nothing-" + suffix + "/test", null).status());
    }

    @Test
    void whatCannotBeAFeedIsRefusedWithWhatToFix() {
        String id = "bad-" + suffix;
        Map<String, Object[]> cases = new LinkedHashMap<>();
        cases.put("id is needed", new Object[] {"id", null});
        cases.put("slug is lower-case letters, digits and single hyphens, at most 40 characters",
                new Object[] {"slug", "Delhi"});
        cases.put("pollIntervalSeconds is needed", new Object[] {"pollIntervalSeconds", null});
        cases.put("licenceNote is needed", new Object[] {"licenceNote", " "});
        cases.put("poll interval must be at least 5 seconds, was PT1S", new Object[] {"pollIntervalSeconds", 1});
        cases.put("poll interval must be at most 300 seconds", new Object[] {"pollIntervalSeconds", 301});
        cases.put("keyPlacement must be NONE, QUERY_PARAMETER or HEADER", new Object[] {"keyPlacement", "COOKIE"});
        cases.put("live feed URL must be an http or https URL", new Object[] {"liveUrl", "ftp://example.org/vp"});
        cases.put("live feed URL must not carry a user name or password",
                new Object[] {"liveUrl", "https://me:pw@example.org/vp"});
        cases.put("liveUrl is not a valid URL", new Object[] {"liveUrl", "https://exa mple.org/"});
        cases.put("this feed needs a key", new Object[] {"key", null});
        cases.put("the key must be 1 to 4096 characters, with no spaces at either end and no control characters",
                new Object[] {"key", " padded "});
        for (Map.Entry<String, Object[]> c : cases.entrySet()) {
            Api.Answer answer = send("POST", "/api/admin/feeds", feed(id, id, c.getValue()));
            assertEquals(400, answer.status(), c.getKey() + ": " + answer.body());
            assertEquals(c.getKey(), answer.json().get("error").asString());
        }
        Api.Answer keyWithoutPlacement = send("POST", "/api/admin/feeds", feed(id, id, "keyPlacement", "NONE",
                "keyName", ""));
        assertEquals("a feed whose key placement is NONE takes no key",
                keyWithoutPlacement.json().get("error").asString());
        assertEquals(400, send("POST", "/api/admin/feeds", "{not json").status());
        assertEquals(400, send("POST", "/api/admin/feeds", null).status());
        assertEquals(404, send("GET", "/api/admin/feeds/" + id, null).status(), "nothing refused was kept");

        assertEquals(201, send("POST", "/api/admin/feeds", feed(id, id)).status());
        Api.Answer sameId = send("POST", "/api/admin/feeds", feed(id, "other-" + suffix));
        assertEquals(409, sameId.status());
        assertEquals("a feed with the id " + id + " already exists", sameId.json().get("error").asString());
        Api.Answer sameSlug = send("POST", "/api/admin/feeds", feed("other-" + suffix, id));
        assertEquals(409, sameSlug.status());
        Api.Answer renamed = send("PUT", "/api/admin/feeds/" + id, feed("renamed-" + suffix, id));
        assertEquals(400, renamed.status());
        assertEquals("a feed's id cannot be changed; remove the feed and add it again",
                renamed.json().get("error").asString());
        Api.Answer moved = send("PUT", "/api/admin/feeds/" + id, feed(id, id, "key", null, "liveUrl",
                "https://elsewhere.example.net/vp.pb"));
        assertEquals("the live feed is moving to another host, so give its key again",
                moved.json().get("error").asString());
        assertEquals(404, send("PUT", "/api/admin/feeds/none-" + suffix, feed("none-" + suffix, id)).status());
    }

    @Test
    void noFeedEndpointAnswersWithoutASession() {
        String id = "guarded-" + suffix;
        assertEquals(201, send("POST", "/api/admin/feeds", feed(id, id)).status());
        String[][] calls = {
            {"GET", "/api/admin/feeds"},
            {"GET", "/api/admin/feeds/" + id},
            {"POST", "/api/admin/feeds"},
            {"PUT", "/api/admin/feeds/" + id},
            {"POST", "/api/admin/feeds/" + id + "/pause"},
            {"POST", "/api/admin/feeds/" + id + "/resume"},
            {"POST", "/api/admin/feeds/" + id + "/test"},
            {"POST", "/api/admin/feeds/test"},
            {"DELETE", "/api/admin/feeds/" + id},
        };
        for (String[] call : calls) {
            Api.Answer answer = api.send(call[0], call[1], call[0].equals("GET") ? null : feed(id, id), null, null);
            assertEquals(401, answer.status(), call[0] + " " + call[1]);
        }
        queries.clear();
        assertEquals(200, send("GET", "/api/admin/feeds/" + id, null).status(), "nothing was removed");
        assertTrue(queries.isEmpty(), "nothing was fetched");
    }
}
