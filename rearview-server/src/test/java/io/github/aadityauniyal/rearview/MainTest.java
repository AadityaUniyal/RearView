package io.github.aadityauniyal.rearview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
        assertEquals(2, run("serve", "--store", "x").code());
        assertTrue(run("serve", "--port", "x").err().contains("--port must be a whole number"));
        assertEquals(2, run("serve", "--seed", "3").code(), "a seed without --simulated");
        assertEquals(2, run("serve", "--days", "3").code(), "days without --simulated");
        assertTrue(run("serve", "--simulated", "--days", "29").err().contains("--days must be 0 to 28"));
        assertEquals(2, run("serve", "--simulated", "--days", "-1").code());
        assertTrue(run().err().contains("serve [--port N] [--simulated] [--seed N] [--days N]"));
    }
}
