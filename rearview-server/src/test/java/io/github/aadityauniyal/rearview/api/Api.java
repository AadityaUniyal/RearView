package io.github.aadityauniyal.rearview.api;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A small HTTP client for the API tests: real requests to the running server, answers read as JSON. */
final class Api {

    /** An answer: its status and its body, as JSON when it is JSON. */
    record Answer(int status, String body, Map<String, List<String>> headers) {

        JsonNode json() {
            return MAPPER.readTree(body);
        }

        String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().get(0)).findFirst().orElse(null);
        }
    }

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private final int port;

    Api(int port) {
        this.port = port;
    }

    /** GETs a path, which must already be URL-encoded. */
    Answer get(String path) {
        return send("GET", path, null, null, null);
    }

    /**
     * Sends a request. {@code body} is sent as JSON when not null; {@code token}, when not null, as a bearer
     * token; {@code contentType} overrides the JSON content type.
     */
    Answer send(String method, String path, String body, String token, String contentType) {
        return request(method, path, body, token == null ? null : "Bearer " + token, contentType);
    }

    /** Sends a request with no body and this exact {@code Authorization} header. */
    Answer sendWithAuthorization(String method, String path, String authorization) {
        return request(method, path, null, authorization, null);
    }

    /** As {@link #sendWithAuthorization(String, String, String)}, with a JSON body. */
    Answer sendWithAuthorization(String method, String path, String authorization, String body) {
        return request(method, path, body, authorization, null);
    }

    private Answer request(String method, String path, String body, String authorization, String contentType) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", contentType == null ? "application/json" : contentType);
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        try {
            HttpResponse<String> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Answer(response.statusCode(), response.body(), response.headers().map());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A string as a JSON string, quotes included. */
    static String quote(String text) {
        return MAPPER.writeValueAsString(text);
    }
}
