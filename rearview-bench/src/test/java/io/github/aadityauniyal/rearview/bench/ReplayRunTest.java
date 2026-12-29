package io.github.aadityauniyal.rearview.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayRunTest {

    @TempDir
    static Path shared;

    private static Workload.Recorded recorded;

    @TempDir
    Path dir;

    /** A small city for an hour: enough to fill a few files, quick to replay. */
    @BeforeAll
    static void record() throws IOException {
        Workload workload = new Workload(7, 3, 8, 10, LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"), 8, 1, 10);
        recorded = workload.record(shared.resolve("recordings"));
    }

    @Test
    void theWorkloadIsRecordedOnceInTheRecordersFormat() {
        assertEquals(360, recorded.snapshots());
        assertTrue(recorded.vehicles() > 0);
        assertTrue(recorded.bytes() > 0);
        Workload again = new Workload(7, 3, 8, 10, LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"), 8, 1, 10);
        assertThrows(IllegalArgumentException.class, () -> again.record(shared.resolve("recordings")));
        assertThrows(IllegalArgumentException.class,
                () -> new Workload(1, 1, 2, 10, LocalDate.of(2026, 3, 2), ZoneId.of("UTC"), 23, 2, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new Workload(1, 1, 2, 10, LocalDate.of(2026, 3, 2), ZoneId.of("UTC"), 8, 1, 1));
    }

    private ReplayRun.Result run(StoreKind kind, Map<String, String> environment) throws IOException {
        return ReplayRun.run(kind, kind.open(dir.resolve(kind.name()), environment), recorded.feedDirectory(), 0, 200,
                3);
    }

    @Test
    void everyStoreIsGivenTheSamePingsAndAnswersTheSameQueries() throws IOException {
        ReplayRun.Result memory = run(StoreKind.MEMORY, Map.of());
        ReplayRun.Result sediment = run(StoreKind.SEDIMENT, Map.of());
        ReplayRun.Result rocks = run(StoreKind.ROCKSDB, Map.of());

        assertEquals(360, memory.snapshots());
        assertTrue(memory.pings() > 1000, String.valueOf(memory.pings()));
        assertEquals(360, memory.writes().count());
        assertEquals(200, memory.tracks().count());
        assertEquals(200, memory.routes().count());
        assertTrue(memory.trackPings() > 0 && memory.routePings() > 0, "the queries found nothing");
        assertTrue(memory.keptUp());
        assertEquals(-1, memory.diskBytes());
        for (ReplayRun.Result other : new ReplayRun.Result[] {sediment, rocks}) {
            // The same seed asks the same questions, so the stores must give the same number of answers.
            assertEquals(memory.pings(), other.pings(), other.store().name());
            assertEquals(memory.trackPings(), other.trackPings(), other.store().name());
            assertEquals(memory.routePings(), other.routePings(), other.store().name());
            assertTrue(other.diskBytes() > 0, other.store().name());
        }
        assertTrue(sediment.engine().contains("write amplification"), sediment.engine());
        assertEquals("", rocks.engine());
        assertEquals("", memory.engine());
    }

    @Test
    void postgresAnswersTheSameWhenATestServerIsGiven() throws IOException {
        String url = System.getenv("REARVIEW_TEST_POSTGRES_URL");
        org.junit.jupiter.api.Assumptions.assumeTrue(url != null, "no test Postgres");
        Map<String, String> environment = new HashMap<>();
        environment.put(StoreKind.POSTGRES_URL, url);
        ReplayRun.Result memory = run(StoreKind.MEMORY, Map.of());
        ReplayRun.Result postgres = run(StoreKind.POSTGRES, environment);
        assertEquals(memory.pings(), postgres.pings());
        assertEquals(memory.trackPings(), postgres.trackPings());
        assertEquals(memory.routePings(), postgres.routePings());
        assertTrue(postgres.diskBytes() > 0);
        // A second run starts from an empty table, not on top of the first.
        assertEquals(memory.pings(), run(StoreKind.POSTGRES, environment).pings());
    }

    @Test
    void aPacedReplayWaitsForTheFeedsOwnRhythm() throws IOException {
        // 360 snapshots 10 s apart, at 3600 times speed: about a second. A paced replay can never finish early,
        // however slow or busy the machine, so only that is checked against the clock here. Whether it also kept
        // up depends on the machine; the rule that decides it is checked below without a clock.
        ReplayRun.Result paced = ReplayRun.run(StoreKind.MEMORY, StoreKind.MEMORY.open(null, Map.of()),
                recorded.feedDirectory(), 3600, 10, 3);
        assertTrue(paced.seconds() >= 0.95, String.valueOf(paced.seconds()));
        assertEquals(recorded.snapshots(), paced.snapshots());
    }

    @Test
    void aReplayKeptUpIfItTookAtMostFivePercentLongerThanThePacedRecording() {
        // Two hours at 100 times speed is 72 s, so up to 75.6 s keeps up.
        assertTrue(ReplayRun.keptUp(72.0, 7200, 100));
        assertTrue(ReplayRun.keptUp(75.6, 7200, 100));
        assertFalse(ReplayRun.keptUp(75.7, 7200, 100));
        assertFalse(ReplayRun.keptUp(1.24, 3590, 3600), "the run that once failed this test on a busy laptop");
        assertTrue(ReplayRun.keptUp(0.99, 3590, 3600));
        assertTrue(ReplayRun.keptUp(1_000_000, 7200, 0), "at speed 0 there is no pace to keep");
    }

    @Test
    void aStoreOnDiskStartsEmptyAndPostgresNeedsAUrlWithoutAPassword() throws IOException {
        Files.createDirectories(dir.resolve("used"));
        Files.writeString(dir.resolve("used/file"), "x");
        assertThrows(IllegalArgumentException.class, () -> StoreKind.SEDIMENT.open(dir.resolve("used"), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> StoreKind.ROCKSDB.open(null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> StoreKind.POSTGRES.open(null, Map.of()));
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> StoreKind.POSTGRES.open(null, Map.of(StoreKind.POSTGRES_URL,
                        "jdbc:postgresql://localhost/x?user=u&password=hunter2")));
        assertFalse(refused.getMessage().contains("hunter2"));
    }

    @Test
    void aWindowStartsInsideTheDataOrAtItsStart() {
        Random random = new Random(1);
        for (int i = 0; i < 100; i++) {
            long start = ReplayRun.start(random, 1000, 10_000, 3000);
            assertTrue(start >= 1000 && start <= 7000, String.valueOf(start));
        }
        assertEquals(1000, ReplayRun.start(random, 1000, 2000, 3000));
    }

    @Test
    void theCommandLineRecordsAndReplays() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errors, true, StandardCharsets.UTF_8);
        Path recordings = dir.resolve("cli");
        assertEquals(0, Bench.run(new String[] {"workload", "--out", recordings.toString(), "--routes", "2",
                "--stops", "6", "--hours", "1"}, out, err, Map.of()), errors.toString(StandardCharsets.UTF_8));
        assertEquals(0, Bench.run(new String[] {"replay", "--recordings", recordings.toString(), "--store",
                "sediment", "--dir", dir.resolve("cli-store").toString(), "--queries", "20"}, out, err, Map.of()),
                errors.toString(StandardCharsets.UTF_8));
        String printed = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(printed.contains("Recorded 360 snapshots of a city of 2 routes"), printed);
        assertTrue(printed.contains("sediment at max: 360 snapshots"), printed);
        assertTrue(printed.lines().anyMatch(line -> line.startsWith("| sediment | max | ")), printed);

        assertEquals(2, Bench.run(new String[] {"replay", "--recordings", recordings.toString(), "--store",
                "mysql"}, out, err, Map.of()));
        assertEquals(2, Bench.run(new String[] {"replay", "--recordings", recordings.toString(), "--store",
                "memory"}, out, err, Map.of()));
        assertEquals("max", Bench.speed(0));
        assertEquals("10x", Bench.speed(10));
        assertEquals("2.5x", Bench.speed(2.5));
    }

    @Test
    void compareGivesEveryStoreTheSameRecordingAndPrintsOneTable() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errors, true, StandardCharsets.UTF_8);
        Path work = dir.resolve("compare");
        assertEquals(0, Bench.run(new String[] {"compare", "--dir", work.toString(), "--stores", "sediment,rocksdb",
                "--routes", "2", "--stops", "6", "--hours", "1", "--queries", "20"}, out, err, Map.of()),
                errors.toString(StandardCharsets.UTF_8));
        String printed = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(printed.contains("Recorded 360 snapshots of a city of 2 routes"), printed);
        assertTrue(printed.contains(Bench.TABLE_HEAD), printed);
        assertEquals(2, Bench.TABLE_HEAD.lines().count(), Bench.TABLE_HEAD);
        assertEquals(10, Bench.TABLE_HEAD.lines().findFirst().orElseThrow().split("\\|", -1).length,
                "nine bars around eight columns, as each row has");
        List<String> rows = printed.lines().filter(line -> line.startsWith("| sediment | max | ")
                || line.startsWith("| rocksdb | max | ")).toList();
        assertEquals(2, rows.size(), printed);
        assertTrue(printed.lastIndexOf(rows.get(0)) > printed.indexOf("| Store |"), "rows follow the head");

        // The same work directory again: it now holds the first run.
        assertEquals(2, Bench.run(new String[] {"compare", "--dir", work.toString(), "--stores", "sediment"}, out,
                err, Map.of()));
        assertEquals(2, Bench.run(new String[] {"compare", "--dir", dir.resolve("twice").toString(), "--stores",
                "sediment,sediment"}, out, err, Map.of()));
        assertEquals(2, Bench.run(new String[] {"compare", "--dir", dir.resolve("memory").toString(), "--stores",
                "memory"}, out, err, Map.of()));
    }

    @Test
    void sedimentsBlockCacheCanBeSetForARun() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errors, true, StandardCharsets.UTF_8);
        assertEquals(0, Bench.run(new String[] {"compare", "--dir", dir.resolve("cache").toString(), "--stores",
                "sediment,rocksdb", "--routes", "2", "--stops", "6", "--hours", "1", "--queries", "20",
                "--block-cache-mb", "0"}, out, err, Map.of()), errors.toString(StandardCharsets.UTF_8));
        String printed = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(printed.lines().anyMatch(line -> line.startsWith("| sediment, 0 MB block cache | max | ")),
                printed);
        assertTrue(printed.lines().anyMatch(line -> line.startsWith("| rocksdb | max | ")), printed);
        assertTrue(printed.contains("block cache 0 hits"), printed);
        assertTrue(printed.contains("of 0 bytes"), "the cache was off: " + printed);
    }
}
