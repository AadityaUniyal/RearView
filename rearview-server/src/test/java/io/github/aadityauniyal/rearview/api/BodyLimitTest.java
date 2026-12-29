package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Request bodies over the limit are refused before anything reads them, with or without a declared length. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BodyLimitTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    private HttpResponse<String> post(HttpRequest.BodyPublisher body) throws IOException, InterruptedException {
        return CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/admin/session"))
                .header("Content-Type", "application/json").POST(body).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] signIn(String name, int padding) {
        return ("{\"name\":\"" + name + "\",\"password\":\"" + "x".repeat(padding) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static HttpRequest.BodyPublisher chunked(byte[] body) {
        // No length is declared, so the body goes in chunks.
        return HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    }

    @Test
    void refusesALargeBodyWhoseLengthIsDeclared() throws IOException, InterruptedException {
        HttpResponse<String> answer = post(HttpRequest.BodyPublishers.ofByteArray(signIn("asha", 100_000)));
        assertEquals(413, answer.statusCode());
        assertTrue(answer.body().contains("larger than " + BodyLimit.MAX_BYTES + " bytes"), answer.body());
    }

    @Test
    void refusesALargeBodySentInChunks() throws IOException, InterruptedException {
        HttpResponse<String> answer = post(chunked(signIn("asha", 100_000)));
        assertEquals(413, answer.statusCode());
    }

    @Test
    void aSmallBodySentInChunksStillReachesTheApi() throws IOException, InterruptedException {
        HttpResponse<String> answer = post(chunked(signIn("body-limit-nobody", 20)));
        assertEquals(401, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("wrong name or password"), answer.body());
    }
}
