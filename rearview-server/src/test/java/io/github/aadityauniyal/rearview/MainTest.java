package io.github.aadityauniyal.rearview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import io.github.aadityauniyal.rearview.admin.Prompt;
import io.github.aadityauniyal.rearview.api.Cities;
import io.github.aadityauniyal.rearview.api.Engine;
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
}
