package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import io.github.aadityauniyal.rearview.admin.FeedRegistry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Reads every endpoint the server has from its route table, so an endpoint added later is checked without anyone
 * remembering to: each one under {@code /api/admin} refuses a request without a live session before it does
 * anything, and nothing outside it changes anything.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminRoutesTest {

    private static final String PASSWORD = "correct horse battery";
    private static final String KEY = "routes-test-KEY-9f8e7d";
    private static final AtomicInteger RUNS = new AtomicInteger();

    /** The one admin endpoint open without a session: signing in. */
    private static final String SIGN_IN = "POST /api/admin/session";

    @LocalServerPort
    int port;

    @Autowired
    AdminAccounts accounts;

    @Autowired
    FeedRegistry registry;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private Api api;
    private String suffix;

    @BeforeEach
    void setUp() throws IOException {
        api = new Api(port);
        suffix = RUNS.incrementAndGet() + "r" + System.nanoTime() % 100_000;
    }

    /** Every endpoint as "METHOD /path/{var}". */
    private Set<String> endpoints() {
        Set<String> endpoints = new TreeSet<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (methods.isEmpty()) {
                    endpoints.add("ANY " + pattern);
                }
                for (RequestMethod method : methods) {
                    endpoints.add(method.name() + " " + pattern);
                }
            }
        }
        return endpoints;
    }

    private String signIn() throws IOException {
        String name = "routes-test-" + suffix + "-" + RUNS.incrementAndGet();
        accounts.create(name, PASSWORD.toCharArray());
        Api.Answer signedIn = api.send("POST", "/api/admin/session",
                "{\"name\":" + Api.quote(name) + ",\"password\":" + Api.quote(PASSWORD) + "}", null, null);
        assertEquals(200, signedIn.status(), signedIn.body());
        return signedIn.json().get("token").asString();
    }

    private String feed(String id) {
        return "{\"id\":\"" + id + "\",\"slug\":\"" + id + "\",\"city\":\"Delhi\",\"agency\":\"Delhi buses\","
                + "\"staticGtfsUrl\":\"https://example.org/gtfs.zip\",\"liveUrl\":\"https://example.org/vp.pb\","
                + "\"keyPlacement\":\"HEADER\",\"keyName\":\"X-Api-Key\",\"key\":\"" + KEY + "\","
                + "\"pollIntervalSeconds\":10,\"licenceNote\":\"test data\"}";
    }

    @Test
    void everyAdminEndpointRefusesARequestWithoutALiveSession() throws IOException {
        String token = signIn();
        String signedOut = signIn();
        assertEquals(204, api.send("DELETE", "/api/admin/session", null, signedOut, null).status());
        String victim = "victim-" + suffix;
        assertEquals(201, api.send("POST", "/api/admin/feeds", feed(victim), token, null).status());

        List<String> checked = new ArrayList<>();
        for (String endpoint : endpoints()) {
            String[] parts = endpoint.split(" ", 2);
            if (!parts[1].startsWith("/api/admin") || endpoint.equals(SIGN_IN)) {
                continue;
            }
            String method = parts[0].equals("ANY") ? "GET" : parts[0];
            // Path variables name the feed that exists, so a request let through would reach it.
            String path = parts[1].replaceAll("\\{[^}]+}", victim);
            String body = method.equals("GET") || method.equals("DELETE") ? null : feed("made-" + suffix);
            for (String authorization : new String[] {null, "Bearer", "Bearer not-a-token", "Bearer " + signedOut,
                    "Basic " + token, "bearer" + token, token}) {
                Api.Answer answer = authorization == null ? api.send(method, path, body, null, null)
                        : api.sendWithAuthorization(method, path, authorization, body);
                assertEquals(401, answer.status(), endpoint + " with " + (authorization == null ? "nothing"
                        : authorization.replace(token, "TOKEN")) + ": " + answer.body());
                assertEquals("Bearer realm=\"rearview\"", answer.header("WWW-Authenticate"));
                assertEquals("{\"error\":\"sign in first\"}", answer.body());
            }
            checked.add(endpoint);
        }
        // The sweep found the endpoints it is meant to guard.
        assertTrue(checked.containsAll(List.of("GET /api/admin/session", "DELETE /api/admin/session",
                "GET /api/admin/feeds", "POST /api/admin/feeds", "GET /api/admin/feeds/{id}",
                "PUT /api/admin/feeds/{id}", "DELETE /api/admin/feeds/{id}", "POST /api/admin/feeds/{id}/pause",
                "POST /api/admin/feeds/{id}/resume", "POST /api/admin/feeds/{id}/test",
                "POST /api/admin/feeds/test")), checked.toString());
        // An encoded slash is part of one segment, so it cannot join or split the admin path around the guard.
        for (String path : List.of("/api%2Fadmin/feeds", "/api/admin%2Ffeeds", "/api%2Fadmin%2Ffeeds")) {
            int status = api.send("POST", path, feed("made-" + suffix), null, null).status();
            assertTrue(status == 401 || status == 404, path + " answered " + status);
        }
        Api.Answer encoded = api.get("/api/admin/feeds/" + victim + "%2Fpause");
        assertEquals(401, encoded.status(), "under /api/admin, so the guard refuses it");
        // Nothing let through: the feed is as it was, and none was made.
        assertTrue(registry.find(victim).isPresent());
        assertEquals("ACTIVE", registry.find(victim).orElseThrow().feed().status().name());
        assertTrue(registry.find("made-" + suffix).isEmpty());
        // Paths that are not endpoints are refused alike, so they say nothing about what exists.
        for (String path : List.of("/api/admin", "/api/admin/", "/api/admin/nothing", "/api/admin/feeds/",
                "/api/admin//feeds", "/api/admin/session/")) {
            assertEquals(401, api.get(path).status(), path);
        }
        assertEquals(401, api.send("POST", "/api/admin/session;x=1", "{}", null, null).status(),
                "only the exact sign-in path is open");
    }

    @Test
    void nothingOutsideTheAdminPathsChangesAnything() {
        for (String endpoint : endpoints()) {
            String[] parts = endpoint.split(" ", 2);
            if (parts[1].startsWith("/api/admin/") || parts[1].equals("/error")) {
                continue;
            }
            assertTrue(parts[0].equals("GET") || parts[0].equals("HEAD"),
                    endpoint + " changes something but is not under /api/admin");
        }
    }

    @Test
    void noAdminAnswerEverHoldsAFeedKey() throws IOException {
        String token = signIn();
        String id = "keyed-" + suffix;
        List<Api.Answer> answers = new ArrayList<>();
        answers.add(api.send("POST", "/api/admin/feeds", feed(id), token, null));
        assertEquals(201, answers.get(0).status(), answers.get(0).body());
        answers.add(api.send("PUT", "/api/admin/feeds/" + id, feed(id), token, null));
        answers.add(api.send("POST", "/api/admin/feeds/" + id + "/pause", null, token, null));
        answers.add(api.send("POST", "/api/admin/feeds/" + id + "/resume", null, token, null));
        answers.add(api.send("POST", "/api/admin/feeds/" + id + "/test", null, token, null));
        answers.add(api.send("POST", "/api/admin/feeds/test", feed(id), token, null));
        answers.add(api.send("POST", "/api/admin/feeds", feed(id), token, null));
        answers.add(api.send("PUT", "/api/admin/feeds/" + id, feed(id).replace("Delhi\"", "\""), token, null));
        for (String endpoint : endpoints()) {
            String[] parts = endpoint.split(" ", 2);
            if (parts[0].equals("GET") && !parts[1].contains("{city}")) {
                answers.add(api.send("GET", parts[1].replace("{id}", id), null, token, null));
            }
        }
        for (Api.Answer answer : answers) {
            assertFalse(answer.body().contains(KEY), "a key was sent back: " + answer.body());
        }
        assertTrue(answers.stream().anyMatch(a -> a.status() == 409), "a refusal was among the answers");
        assertTrue(answers.stream().anyMatch(a -> a.status() == 400), "a refusal was among the answers");
    }
}
