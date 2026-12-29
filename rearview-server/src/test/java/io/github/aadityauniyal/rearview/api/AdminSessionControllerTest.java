package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

/** Signing in and out over HTTP, with the real password hash. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminSessionControllerTest {

    private static final String PASSWORD = "correct horse battery";
    private static final AtomicInteger NAMES = new AtomicInteger();

    @LocalServerPort
    int port;

    @Autowired
    AdminAccounts accounts;

    private Api api;
    private String name;

    @BeforeEach
    void makeAnAdmin() throws IOException {
        api = new Api(port);
        // The accounts and the throttle outlive one test, so each test has its own admin.
        name = "session-test-" + NAMES.incrementAndGet() + "-" + System.nanoTime() % 100_000;
        accounts.create(name, PASSWORD.toCharArray());
    }

    private Api.Answer signIn(String who, String password) {
        return api.send("POST", "/api/admin/session",
                "{\"name\":" + Api.quote(who) + ",\"password\":" + Api.quote(password) + "}", null, null);
    }

    @Test
    void signsInAndOut() {
        Api.Answer signedIn = signIn(name, PASSWORD);
        assertEquals(200, signedIn.status(), signedIn.body());
        JsonNode body = signedIn.json();
        assertEquals(name, body.get("name").asString());
        String token = body.get("token").asString();
        assertTrue(token.length() >= 43);
        Instant expires = Instant.parse(body.get("expiresAt").asString());
        assertTrue(expires.isAfter(Instant.now().plusSeconds(29 * 60)), "thirty minutes from now");
        assertFalse(signedIn.body().contains(PASSWORD));
        assertEquals("no-store", signedIn.header("Cache-Control"), "the token is never cached");

        Api.Answer current = api.send("GET", "/api/admin/session", null, token, null);
        assertEquals(200, current.status());
        assertEquals("no-store", current.header("Cache-Control"));
        assertEquals("no-store", api.get("/api/admin/feeds").header("Cache-Control"), "refused answers too");
        assertEquals(name, current.json().get("name").asString());
        assertFalse(current.body().contains(token), "the token is shown only at sign-in");

        assertEquals(204, api.send("DELETE", "/api/admin/session", null, token, null).status());
        assertEquals(401, api.send("GET", "/api/admin/session", null, token, null).status(), "signed out");
    }

    @Test
    void everyAdminPathNeedsALiveSession() {
        String token = signIn(name, PASSWORD).json().get("token").asString();
        String[][] refused = {
            {"GET", "/api/admin/session", null},
            {"DELETE", "/api/admin/session", null},
            {"GET", "/api/admin/session", "Bearer"},
            {"GET", "/api/admin/session", "Bearer not-a-token"},
            {"GET", "/api/admin/session", "Basic " + token},
            {"GET", "/api/admin/feeds", null},
            {"GET", "/api/admin", null},
            {"GET", "/api/admin/nothing-here", null},
        };
        for (String[] request : refused) {
            Api.Answer answer = request[2] == null ? api.send(request[0], request[1], null, null, null)
                    : api.sendWithAuthorization(request[0], request[1], request[2]);
            assertEquals(401, answer.status(), String.join(" ", request[0], request[1], String.valueOf(request[2])));
            assertEquals("sign in first", answer.json().get("error").asString());
            assertEquals("Bearer realm=\"rearview\"", answer.header("WWW-Authenticate"));
        }
        assertEquals(404, api.send("GET", "/api/admin/nothing-here", null, token, null).status(),
                "with a session, a path that does not exist is just not found");
    }

    @Test
    void aWrongPasswordAndAnUnknownNameGetTheSameAnswer() {
        Api.Answer wrong = signIn(name, "correct horse batterY");
        Api.Answer unknown = signIn("nobody-" + name, PASSWORD);
        assertEquals(401, wrong.status());
        assertEquals(401, unknown.status());
        assertEquals("wrong name or password", wrong.json().get("error").asString());
        assertEquals(wrong.body(), unknown.body());
    }

    @Test
    void refusesRequestsItCannotRead() {
        String[][] cases = {
            {null, null, "400", "name and password are needed"},
            {"{\"name\":\"x\"}", null, "400", "name and password are needed"},
            {"{\"password\":\"x\"}", null, "400", "name and password are needed"},
            {"{name: x", null, "400", "the request body is not valid JSON"},
            {"name=x&password=y", "application/x-www-form-urlencoded", "415",
                "send the request body as application/json"},
        };
        for (String[] c : cases) {
            Api.Answer answer = api.send("POST", "/api/admin/session", c[0], null, c[1]);
            assertEquals(Integer.parseInt(c[2]), answer.status(), String.valueOf(c[0]));
            assertEquals(c[3], answer.json().get("error").asString(), String.valueOf(c[0]));
        }
        String token = signIn(name, PASSWORD).json().get("token").asString();
        Api.Answer put = api.send("PUT", "/api/admin/session", "{}", token, null);
        assertEquals(405, put.status());
        assertEquals("PUT is not allowed here", put.json().get("error").asString());
    }

    @Test
    void slowsDownGuessingAtOneName() {
        for (int i = 0; i < 5; i++) {
            assertEquals(401, signIn(name, "wrong password " + i).status());
        }
        Api.Answer locked = signIn(name, PASSWORD);
        assertEquals(429, locked.status(), "even the right password waits");
        assertEquals("60", locked.header("Retry-After"));
        assertEquals("too many failed sign-ins for this name; try again in 60 s",
                locked.json().get("error").asString());
    }
}
