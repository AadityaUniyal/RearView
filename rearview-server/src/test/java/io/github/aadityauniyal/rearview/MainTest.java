package io.github.aadityauniyal.rearview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import io.github.aadityauniyal.rearview.admin.Prompt;
import io.github.aadityauniyal.rearview.api.Cities;
import io.github.aadityauniyal.rearview.api.Engine;
import io.github.aadityauniyal.rearview.api.LiveFeedRunnerTest;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

class MainTest {

    @TempDir
    Path dir;

    private record Run(int code, String out, String err) {
    }

    private static Run run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void simulatesRecordsAndReportsTheSameFigures() {
        Run simulated = run("simulate", "--hours", "1", "--record", dir.toString());
        assertEquals(0, simulated.code(), simulated.err());
        assertTrue(simulated.out().contains("Simulated city: 6 routes"), simulated.out());
        assertTrue(simulated.out().contains("snapshots                      360"), simulated.out());

        Run report = run("report", "--recordings", dir.toString(), "--feed", Main.SIMULATED_FEED);
        assertEquals(0, report.code(), report.err());
        assertTrue(report.out().startsWith("Read 360 snapshots of simulated"), report.out());
        String figures = simulated.out().substring(simulated.out().indexOf("snapshots"),
                simulated.out().indexOf("live trip ids"));
        assertTrue(report.out().contains(figures), report.out());
    }

    @Test
    void replaysARecordingIntoAStoreAndReadsATrackBack() {
        Path recordings = dir.resolve("recordings");
        Path store = dir.resolve("store");
        assertEquals(0, run("simulate", "--hours", "1", "--record", recordings.toString()).code());
        Run replay = run("replay", "--recordings", recordings.toString(), "--feed", Main.SIMULATED_FEED, "--store",
                store.toString(), "--feed-number", "4");
        assertEquals(0, replay.code(), replay.err());
        assertTrue(replay.out().startsWith("Replayed 360 snapshots (0 not GTFS-Realtime, 0 damaged files) as feed 4"),
                replay.out());
        assertTrue(replay.out().contains("Engine: files per level"), replay.out());

        Run track = run("track", "--store", store.toString(), "--vehicle", "SIM-0001", "--feed-number", "4",
                "--limit", "5");
        assertEquals(0, track.code(), track.err());
        assertTrue(track.out().startsWith("5 pings of SIM-0001"), track.out());
        Run otherFeed = run("track", "--store", store.toString(), "--vehicle", "SIM-0001", "--feed-number", "5");
        assertTrue(otherFeed.out().startsWith("0 pings of SIM-0001"), otherFeed.out());
        assertEquals(2, run("replay", "--recordings", recordings.toString(), "--feed", "simulated").code());
        assertEquals(2, run("track", "--store", store.toString(), "--vehicle", "v", "--feed-number", "70000").code());
    }

    @Test
    void checksArrivalsOnACleanSimulatedDay() {
        Run run = run("check-arrivals", "--clean", "--no-skew", "--seed", "4", "--poll-seconds", "20");
        assertEquals(0, run.code(), run.err());
        assertTrue(run.out().contains("clean feed without clock skew"), run.out());
        assertTrue(run.out().contains("precision 100.0%"), run.out());
        assertEquals(2, run("check-arrivals", "--poll-seconds", "0").code());
    }

    @Test
    void pollsTheSimulatorOnTheWallClock() {
        Run polled = run("poll-simulated", "--seconds", "6", "--record", dir.toString());
        assertEquals(0, polled.code(), polled.err());
        assertTrue(polled.out().contains(": 1 requests") || polled.out().contains(": 2 requests"), polled.out());
    }

    @Test
    void explainsBadArguments() {
        assertEquals(2, run().code());
        assertEquals(2, run("fly").code());
        assertEquals(2, run("simulate", "--hours").code());
        assertEquals(2, run("simulate", "--hours", "many").code());
        assertEquals(2, run("report", "--recordings", dir.toString()).code());
        Run escape = run("report", "--recordings", dir.toString(), "--feed", "../etc");
        assertEquals(2, escape.code());
        assertTrue(escape.err().contains("feed id must be"));
    }

    @Test
    void serveRefusesBadOptionsBeforeStartingAnything() {
        assertEquals(2, run("serve", "--port", "70000").code());
        assertEquals(2, run("serve", "--port", "-1").code());
        assertEquals(2, run("serve", "--recordings", "x").code(), "an option serve does not take");
        assertTrue(run("serve", "--port", "x").err().contains("--port must be a whole number"));
        assertEquals(2, run("serve", "--seed", "3").code(), "a seed without --simulated");
        assertEquals(2, run("serve", "--days", "3").code(), "days without --simulated");
        assertTrue(run("serve", "--simulated", "--days", "29").err().contains("--days must be 0 to 28"));
        assertEquals(2, run("serve", "--simulated", "--days", "-1").code());
        assertTrue(run().err().contains("serve [--port N] [--store DIR] [--simulated] [--seed N] [--days N]"));
        assertTrue(run().err().contains("create-admin --store DIR [--name NAME]"));
    }

    @Test
    void servesTheSimulatedCityFromAThrowawayEngineItRemovesWhenStopped() throws Exception {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Main.Started started = Main.start(new String[] {"serve", "--port", "0", "--simulated", "--days", "0"},
                new PrintStream(err, true, StandardCharsets.UTF_8));
        String log = err.toString(StandardCharsets.UTF_8);
        assertEquals(0, started.code(), log);
        ConfigurableApplicationContext context = started.context().orElseThrow();
        Engine engine = context.getBean(Engine.class);
        Path store;
        try {
            Matcher stored = Pattern.compile("storing the simulated city in (.+)").matcher(log);
            assertTrue(stored.find(), log);
            store = Path.of(stored.group(1).trim());
            assertTrue(Files.isDirectory(store));
            assertTrue(context.getBean(Cities.class).find(Main.SIMULATED_CITY).isPresent());
            assertTrue(engine.current().isPresent());

            String port = context.getEnvironment().getProperty("local.server.port");
            HttpResponse<String> stats = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/api/engine/stats")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stats.statusCode(), stats.body());
        } finally {
            context.close();
        }
        assertFalse(Files.exists(store), "the store is removed when the server stops");
        assertTrue(engine.current().isEmpty(), "the engine is let go before it is closed");
    }

    /** A console that gives these answers, then the end of input. */
    private static Prompt answering(String... answers) {
        Deque<String> queue = new ArrayDeque<>(List.of(answers));
        return new Prompt() {
            @Override
            public String line(String question) {
                return queue.poll();
            }

            @Override
            public char[] password(String question) {
                String answer = queue.poll();
                return answer == null ? null : answer.toCharArray();
            }
        };
    }

    private static Main.Started serveStore(Path store, Optional<Prompt> prompt, ByteArrayOutputStream err) {
        return Main.start(new String[] {"serve", "--port", "0", "--store", store.toString()},
                new PrintStream(err, true, StandardCharsets.UTF_8), prompt);
    }

    @Test
    void aStoredServerAsksForItsFirstAdminOnceAndKeepsIt() throws Exception {
        Path store = dir.resolve("store");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Main.Started first = serveStore(store, Optional.of(answering("asha", "correct horse battery",
                "correct horse battery")), err);
        assertEquals(0, first.code(), err.toString(StandardCharsets.UTF_8));
        first.context().orElseThrow().close();
        String said = err.toString(StandardCharsets.UTF_8);
        assertTrue(said.contains("No admin exists yet. Create the first one"), said);
        assertTrue(said.contains("created admin asha"), said);
        assertFalse(said.contains("correct horse"), "the password is never echoed");

        ByteArrayOutputStream again = new ByteArrayOutputStream();
        Main.Started second = serveStore(store, Optional.of(answering()), again);
        assertEquals(0, second.code());
        try {
            assertFalse(again.toString(StandardCharsets.UTF_8).contains("No admin"), "the admin was kept");
            AdminAccounts accounts = second.context().orElseThrow().getBean(AdminAccounts.class);
            assertTrue(accounts.signIn("asha", "correct horse battery".toCharArray()).ok());
        } finally {
            second.context().orElseThrow().close();
        }
    }

    @Test
    void withoutAConsoleItSaysHowToMakeTheFirstAdmin() throws Exception {
        Path store = dir.resolve("store");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Main.Started started = serveStore(store, Optional.empty(), err);
        assertEquals(0, started.code());
        started.context().orElseThrow().close();
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("create-admin --store " + store + " --name NAME"));

        assertEquals(2, Main.createAdmin(Map.of("store", store.toString()), Optional.empty(),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)), "no console, no admin");
        ByteArrayOutputStream made = new ByteArrayOutputStream();
        assertEquals(0, Main.createAdmin(Map.of("store", store.toString(), "name", "ravi"),
                Optional.of(answering("correct horse battery", "correct horse battery")),
                new PrintStream(made, true, StandardCharsets.UTF_8)));
        assertTrue(made.toString(StandardCharsets.UTF_8).contains("created admin ravi"));
        assertEquals(1, Main.createAdmin(Map.of("store", store.toString(), "name", "ravi"),
                Optional.of(answering("another long password", "another long password")),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)), "ravi exists");
        assertTrue(run("create-admin").err().contains("--store is needed"));
    }

    @Test
    void aStoreInUseIsNotOpenedTwice() throws Exception {
        Path store = dir.resolve("store");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Main.Started started = serveStore(store, Optional.empty(), err);
        try {
            ByteArrayOutputStream second = new ByteArrayOutputStream();
            assertEquals(1, serveStore(store, Optional.empty(), second).code());
            assertTrue(second.toString(StandardCharsets.UTF_8).contains("failed to start the server"));
        } finally {
            started.context().orElseThrow().close();
        }
    }

    private static HttpResponse<String> http(String method, int port, String path, String token, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String signIn(int port) throws Exception {
        HttpResponse<String> signedIn = http("POST", port, "/api/admin/session", null,
                "{\"name\":\"asha\",\"password\":\"correct horse battery\"}");
        assertEquals(200, signedIn.statusCode(), signedIn.body());
        Matcher token = Pattern.compile("\"token\":\"([^\"]+)\"").matcher(signedIn.body());
        assertTrue(token.find(), signedIn.body());
        return token.group(1);
    }

    private static int port(Main.Started started) {
        return Integer.parseInt(started.context().orElseThrow().getEnvironment().getProperty("local.server.port"));
    }

    private static void waitFor(String what, java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
        while (!condition.call()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(50);
        }
    }

    @Test
    void aStoredServerServesAFeedAnAdminAddsAndKeepsItAcrossARestart() throws Exception {
        com.sun.net.httpserver.HttpServer publisher = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        publisher.createContext("/gtfs.zip", exchange -> {
            byte[] zip = LiveFeedRunnerTest.timetableZip();
            exchange.sendResponseHeaders(200, zip.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
                out.write(zip);
            }
        });
        publisher.createContext("/vp.pb", exchange -> {
            byte[] positions = LiveFeedRunnerTest.positions(java.time.Instant.now());
            exchange.sendResponseHeaders(200, positions.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
                out.write(positions);
            }
        });
        publisher.start();
        String base = "http://127.0.0.1:" + publisher.getAddress().getPort();
        Path store = dir.resolve("store");
        try {
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            Main.Started first = serveStore(store, Optional.of(answering("asha", "correct horse battery",
                    "correct horse battery")), err);
            assertEquals(0, first.code(), err.toString(StandardCharsets.UTF_8));
            try {
                int port = port(first);
                String token = signIn(port);
                HttpResponse<String> added = http("POST", port, "/api/admin/feeds", token, "{\"id\":\"delhi-buses\","
                        + "\"slug\":\"delhi\",\"city\":\"Delhi\",\"agency\":\"Delhi buses\",\"staticGtfsUrl\":\""
                        + base + "/gtfs.zip\",\"liveUrl\":\"" + base + "/vp.pb\",\"pollIntervalSeconds\":10,"
                        + "\"licenceNote\":\"test data, credit Delhi buses\"}");
                assertEquals(201, added.statusCode(), added.body());
                waitFor("the city's live buses", () -> http("GET", port, "/api/cities/delhi/live", null, null).body()
                        .contains("DL1PC0001"));
                assertTrue(http("GET", port, "/api/cities", null, null).body().contains("\"delhi\""));
            } finally {
                first.context().orElseThrow().close();
            }

            ByteArrayOutputStream again = new ByteArrayOutputStream();
            Main.Started second = serveStore(store, Optional.of(answering()), again);
            assertEquals(0, second.code(), again.toString(StandardCharsets.UTF_8));
            try {
                int port = port(second);
                assertTrue(again.toString(StandardCharsets.UTF_8).contains("serving 1 feed(s) added by admins"));
                String listed = http("GET", port, "/api/admin/feeds", signIn(port), null).body();
                assertTrue(listed.contains("\"id\":\"delhi-buses\""), listed);
                waitFor("the city after the restart", () -> http("GET", port, "/api/cities", null, null).body()
                        .contains("\"delhi\""));
            } finally {
                second.context().orElseThrow().close();
            }
        } finally {
            publisher.stop(0);
        }
    }

    @Test
    void aFeedKeyIsKeptSealedAcrossARestartAndNeverShown() throws Exception {
        String feedKey = "feed-key-" + Long.toHexString(System.nanoTime());
        String master = io.github.aadityauniyal.rearview.admin.MasterKey.generate();
        Map<String, String> environment = Map.of(io.github.aadityauniyal.rearview.admin.MasterKey.VARIABLE, master);
        com.sun.net.httpserver.HttpServer publisher = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        publisher.createContext("/gtfs.zip", exchange -> {
            byte[] zip = LiveFeedRunnerTest.timetableZip();
            exchange.sendResponseHeaders(200, zip.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
                out.write(zip);
            }
        });
        publisher.createContext("/vp.pb", exchange -> {
            boolean keyed = ("key=" + feedKey).equals(exchange.getRequestURI().getRawQuery());
            byte[] positions = keyed ? LiveFeedRunnerTest.positions(java.time.Instant.now()) : new byte[0];
            exchange.sendResponseHeaders(keyed ? 200 : 403, positions.length == 0 ? -1 : positions.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
                out.write(positions);
            }
        });
        publisher.start();
        String base = "http://127.0.0.1:" + publisher.getAddress().getPort();
        String feed = "{\"id\":\"delhi-buses\",\"slug\":\"delhi\",\"city\":\"Delhi\",\"agency\":\"Delhi buses\","
                + "\"staticGtfsUrl\":\"" + base + "/gtfs.zip\",\"liveUrl\":\"" + base + "/vp.pb\","
                + "\"keyPlacement\":\"QUERY_PARAMETER\",\"keyName\":\"key\",\"key\":\"" + feedKey + "\","
                + "\"pollIntervalSeconds\":10,\"licenceNote\":\"test data\"}";
        Path store = dir.resolve("store");
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(said, true, StandardCharsets.UTF_8);
        String[] serve = {"serve", "--port", "0", "--store", store.toString()};
        try {
            Main.Started first = Main.start(serve, err, Optional.of(answering("asha", "correct horse battery",
                    "correct horse battery")), environment);
            assertEquals(0, first.code(), said.toString(StandardCharsets.UTF_8));
            try {
                int port = port(first);
                HttpResponse<String> added = http("POST", port, "/api/admin/feeds", signIn(port), feed);
                assertEquals(201, added.statusCode(), added.body());
                assertFalse(added.body().contains(feedKey));
                waitFor("buses fetched with the key", () -> http("GET", port, "/api/cities/delhi/live", null, null)
                        .body().contains("DL1PC0001"));
            } finally {
                first.context().orElseThrow().close();
            }
            assertFalse(io.github.aadityauniyal.rearview.admin.SealedFeedKeysTest.anyFileHolds(store,
                    feedKey.getBytes(StandardCharsets.UTF_8)), "the key is in no file of the store in the clear");

            Main.Started second = Main.start(serve, err, Optional.of(answering()), environment);
            assertEquals(0, second.code(), said.toString(StandardCharsets.UTF_8));
            try {
                int port = port(second);
                waitFor("buses fetched with the unsealed key", () -> http("GET", port, "/api/cities/delhi/live", null,
                        null).body().contains("DL1PC0001"));
            } finally {
                second.context().orElseThrow().close();
            }

            Main.Started without = Main.start(serve, err, Optional.of(answering()), Map.of());
            assertEquals(0, without.code(), said.toString(StandardCharsets.UTF_8));
            try {
                int port = port(without);
                assertTrue(said.toString(StandardCharsets.UTF_8).contains("No REARVIEW_MASTER_KEY is set"));
                String token = signIn(port);
                assertTrue(http("GET", port, "/api/admin/feeds/delhi-buses", token, null).body()
                        .contains("\"state\":\"needs a key\""));
                HttpResponse<String> refused = http("POST", port, "/api/admin/feeds", token,
                        feed.replace("delhi-buses", "noida-buses").replace("\"delhi\"", "\"noida\""));
                assertEquals(503, refused.statusCode(), refused.body());
            } finally {
                without.context().orElseThrow().close();
            }

            Main.Started wrong = Main.start(serve, err, Optional.of(answering()), Map.of(
                    io.github.aadityauniyal.rearview.admin.MasterKey.VARIABLE,
                    io.github.aadityauniyal.rearview.admin.MasterKey.generate()));
            assertEquals(1, wrong.code(), "a store is not served with the wrong master key");
            assertTrue(said.toString(StandardCharsets.UTF_8).contains("sealed with another master key"));
        } finally {
            publisher.stop(0);
        }
        String log = said.toString(StandardCharsets.UTF_8);
        assertFalse(log.contains(feedKey), "the feed key is never logged");
        assertFalse(log.contains(master), "the master key is never logged");
    }

    @Test
    void makesAMasterKeyAndRefusesABadOne() {
        Run made = run("new-master-key");
        assertEquals(0, made.code());
        assertTrue(made.out().matches("REARVIEW_MASTER_KEY=[A-Za-z0-9+/]{43}=\\R"), made.out());
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Main.Started bad = Main.start(new String[] {"serve", "--port", "0"},
                new PrintStream(err, true, StandardCharsets.UTF_8), Optional.empty(),
                Map.of("REARVIEW_MASTER_KEY", "too-short"));
        assertEquals(2, bad.code());
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("REARVIEW_MASTER_KEY must be 32 random bytes"));
        assertFalse(err.toString(StandardCharsets.UTF_8).contains("too-short"));
    }
}
