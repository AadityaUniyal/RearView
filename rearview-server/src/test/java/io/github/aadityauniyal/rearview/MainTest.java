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
}
