package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.SyncMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EngineControllerTest {

    @LocalServerPort
    int port;

    @Autowired
    Engine engine;

    @TempDir
    Path directory;

    private Sediment sediment;

    @AfterEach
    void closeTheEngine() throws IOException {
        engine.clear();
        if (sediment != null) {
            sediment.close();
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void reportsTheEnginesCountersAndLevels() throws IOException {
        // A small memtable flushed in the writing thread, so the writes below leave tables at once.
        sediment = Sediment.open(directory, Options.defaults().withSyncMode(SyncMode.NONE)
                .withMemtableBytes(16 * 1024).withBackgroundWork(false));
        for (int i = 0; i < 2000; i++) {
            sediment.put(bytes(String.format("key-%05d", i)), bytes("value ".repeat(10) + i));
        }
        sediment.get(bytes("key-00007"));
        sediment.get(bytes("key-00007"));
        sediment.get(bytes("absent"));
        engine.use(sediment);

        Api.Answer answer = new Api(port).get("/api/engine/stats");
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = answer.json();
        assertEquals(7, body.get("filesPerLevel").size());
        assertEquals(7, body.get("bytesPerLevel").size());
        long files = 0;
        long bytes = 0;
        for (int level = 0; level < 7; level++) {
            files += body.get("filesPerLevel").get(level).asLong();
            bytes += body.get("bytesPerLevel").get(level).asLong();
        }
        assertTrue(files > 0, "the writes left table files");
        assertEquals(bytes, body.get("tableBytes").asLong());
        assertTrue(body.get("flushes").asLong() > 0);
        long user = body.get("userBytesWritten").asLong();
        assertTrue(user > 2000 * 70, "user bytes " + user);
        assertTrue(body.get("logBytesWritten").asLong() >= user, "the log holds every byte written");
        assertTrue(body.get("writeAmplification").asDouble() > 1, "the log and the flushes each wrote it once");
        assertTrue(body.get("spaceAmplification").asDouble() >= 1);
        assertTrue(body.get("tableProbes").asLong() > 0, "the lookups looked in tables");
        assertTrue(body.get("filterSkips").asLong() <= body.get("tableProbes").asLong());
        assertTrue(body.get("blockCacheMisses").asLong() > 0, "the first read of key-00007 went to its file");
        assertTrue(body.get("blockCacheHits").asLong() > 0, "the second found its block in the cache");
        assertEquals(Options.defaults().blockCacheBytes(), body.get("blockCacheCapacity").asLong());
        assertTrue(body.get("blockCacheBytes").asLong() > 0);
        assertTrue(body.get("at").asString().endsWith("Z"));
    }

    @Test
    void saysSoWhenTheServerHasNoEngine() {
        Api.Answer answer = new Api(port).get("/api/engine/stats");
        assertEquals(404, answer.status());
        assertEquals("this server keeps its data in memory, not in Sediment", answer.json().get("error").asString());
    }
}
