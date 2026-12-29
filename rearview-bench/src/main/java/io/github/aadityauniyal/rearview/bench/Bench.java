package io.github.aadityauniyal.rearview.bench;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The benchmarks' command line.
 *
 * <pre>
 * workload --out DIR [--seed N] [--routes N] [--stops N] [--headway MIN] [--from HOUR] [--hours H]
 *          [--poll-seconds S]
 *     Records a simulated city's feed into DIR/bench, by default some 300 routes over two morning hours.
 * replay   --recordings DIR --store sediment|rocksdb|postgres [--dir DIR] [--speed X] [--queries N] [--seed N]
 *     Replays a recorded feed into an empty store and times its writes and its queries. Speed 0, the default,
 *     is as fast as the store takes it. Sediment and RocksDB need a new --dir; Postgres reads its JDBC URL from
 *     REARVIEW_BENCH_POSTGRES_URL and uses only the rearview_bench schema.
 * compare  --dir DIR [--stores sediment,rocksdb,postgres] [workload options] [--speed X] [--queries N]
 *          [--block-cache-mb N]
 *     Records one workload into DIR/recordings, replays it into each store in turn under DIR, and prints one
 *     table of them all. DIR must be new or empty. --block-cache-mb sets Sediment's block cache, for replay too;
 *     without it Sediment runs with its default.
 * recovery --dir DIR [--snapshots N] [--trials N]
 *     Kills a writing process after N polls of 1,000 buses and times reopening its store, for Sediment as RearView
 *     runs it, Sediment with a 64 MB memtable, and RocksDB, each --trials times. DIR must be new or empty.
 * </pre>
 */
public final class Bench {

    private Bench() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err, System.getenv()));
    }

    static int run(String[] args, PrintStream out, PrintStream err, Map<String, String> environment) {
        if (args.length == 0) {
            err.println(usage());
            return 2;
        }
        try {
            Map<String, String> options = options(args);
            switch (args[0]) {
                case "workload" -> workload(options, out);
                case "replay" -> replay(options, out, environment);
                case "compare" -> compare(options, out, environment);
                case "recovery" -> recovery(options, out);
                default -> {
                    err.println("unknown command " + args[0] + "\n" + usage());
                    return 2;
                }
            }
            return 0;
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            return 2;
        } catch (IOException e) {
            err.println("failed: " + e.getMessage());
            return 1;
        }
    }

    static String usage() {
        return """
                usage: workload --out DIR [--seed N] [--routes N] [--stops N] [--headway MIN] [--from HOUR] \
                [--hours H] [--poll-seconds S]
                       replay --recordings DIR --store sediment|rocksdb|postgres [--dir DIR] [--speed X] \
                [--queries N] [--seed N]
                       compare --dir DIR [--stores sediment,rocksdb,postgres] [workload options] [--speed X] \
                [--queries N] [--block-cache-mb N]
                       recovery --dir DIR [--snapshots N] [--trials N]""";
    }

    /** The table's head, for the rows {@link #row} prints. */
    static final String TABLE_HEAD = """
            | Store | Speed | Pings/s | Kept up | Write p50 / p99 (us) | Track p50 / p99 (us) \
            | Route p50 / p99 (us) | On disk (MB) |
            |---|---|---:|---|---:|---:|---:|---:|""";

    private static void workload(Map<String, String> options, PrintStream out) throws IOException {
        record(workloadOf(options), Path.of(required(options, "out")), out);
    }

    private static Workload.Recorded record(Workload workload, Path root, PrintStream out) throws IOException {
        Workload.Recorded recorded = workload.record(root);
        out.printf(Locale.ROOT, "Recorded %d snapshots of a city of %d routes and %d buses: %.1f MB in %s%n",
                recorded.snapshots(), workload.routes(), recorded.vehicles(), recorded.bytes() / 1e6,
                recorded.feedDirectory());
        return recorded;
    }

    private static Workload workloadOf(Map<String, String> options) {
        long seed = number(options, "seed", 1);
        Workload defaults = Workload.city(seed);
        Workload workload = new Workload(seed, (int) number(options, "routes", defaults.routes()),
                (int) number(options, "stops", defaults.stopsPerRoute()),
                (int) number(options, "headway", defaults.headwayMinutes()), LocalDate.of(2026, 3, 2),
                ZoneId.of("Asia/Kolkata"), (int) number(options, "from", defaults.fromHour()),
                (int) number(options, "hours", defaults.hours()),
                (int) number(options, "poll-seconds", defaults.pollSeconds()));
        return workload;
    }

    private static void compare(Map<String, String> options, PrintStream out, Map<String, String> environment)
            throws IOException {
        Path dir = Path.of(required(options, "dir"));
        List<StoreKind> kinds = new ArrayList<>();
        for (String name : options.getOrDefault("stores", "sediment,rocksdb,postgres").split(",")) {
            StoreKind kind = StoreKind.parse(name.trim());
            if (kind == StoreKind.MEMORY || kinds.contains(kind)) {
                throw new IllegalArgumentException("--stores lists sediment, rocksdb and postgres, each once");
            }
            kinds.add(kind);
        }
        Workload workload = workloadOf(options);
        double speed = speedOf(options);
        int queries = (int) number(options, "queries", 2000);
        requireEmpty(dir);
        Workload.Recorded recorded = record(workload, dir.resolve("recordings"), out);
        List<String> rows = new ArrayList<>();
        for (StoreKind kind : kinds) {
            Path storeDir = kind == StoreKind.POSTGRES ? null : dir.resolve(kind.name().toLowerCase(Locale.ROOT));
            ReplayRun.Result result = ReplayRun.run(kind, kind.open(storeDir, environment, blockCacheBytes(options)),
                    recorded.feedDirectory(), speed, queries, workload.seed());
            details(result, out);
            rows.add(row(result, label(kind, options)));
        }
        out.println();
        out.println(TABLE_HEAD);
        rows.forEach(out::println);
    }

    private static void replay(Map<String, String> options, PrintStream out, Map<String, String> environment)
            throws IOException {
        Path recordings = Path.of(required(options, "recordings"));
        Path feedDirectory = Files.isDirectory(recordings.resolve(Workload.FEED_ID))
                ? recordings.resolve(Workload.FEED_ID) : recordings;
        if (!Files.isDirectory(feedDirectory)) {
            throw new IllegalArgumentException("no recording in " + recordings);
        }
        StoreKind kind = StoreKind.parse(required(options, "store"));
        if (kind == StoreKind.MEMORY) {
            throw new IllegalArgumentException("--store is sediment, rocksdb or postgres");
        }
        double speed = speedOf(options);
        int queries = (int) number(options, "queries", 2000);
        Path dir = options.containsKey("dir") ? Path.of(options.get("dir")) : null;
        ReplayRun.Result result = ReplayRun.run(kind, kind.open(dir, environment, blockCacheBytes(options)),
                feedDirectory, speed, queries, number(options, "seed", 1));
        details(result, out);
        out.println(row(result, label(kind, options)));
    }

    /** The recovery table's head, for {@link #recovery}. */
    static final String RECOVERY_HEAD = """
            | Store | Memtable | Pings written | Log to replay, most (MB) | Open, median (ms) | Open, slowest (ms) \
            | Pings lost |
            |---|---|---:|---:|---:|---:|---:|""";

    private static void recovery(Map<String, String> options, PrintStream out) throws IOException {
        Path dir = Path.of(required(options, "dir"));
        int snapshots = (int) number(options, "snapshots", 300);
        int trials = (int) number(options, "trials", 3);
        if (snapshots < 1 || trials < 1) {
            throw new IllegalArgumentException("--snapshots and --trials must be at least 1");
        }
        requireEmpty(dir);
        // Sediment as RearView runs it, Sediment with RocksDB's default write buffer, and RocksDB as it comes.
        record Setup(StoreKind store, long memtableBytes, String label) {
        }
        List<Setup> setups = List.of(new Setup(StoreKind.SEDIMENT, 0, "4 MB (default)"),
                new Setup(StoreKind.SEDIMENT, 64L << 20, "64 MB"),
                new Setup(StoreKind.ROCKSDB, 0, "64 MB (default)"));
        List<String> rows = new ArrayList<>();
        for (Setup setup : setups) {
            List<CrashRecovery.Trial> done = new ArrayList<>();
            for (int t = 0; t < trials; t++) {
                Path trialDir = dir.resolve(setup.store().name().toLowerCase(Locale.ROOT) + "-"
                        + (setup.memtableBytes() >> 20) + "-" + t);
                CrashRecovery.Trial trial;
                try {
                    trial = CrashRecovery.trial(setup.store(), trialDir, snapshots, setup.memtableBytes());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                }
                out.printf(Locale.ROOT, "%s, memtable %s: killed after %d pings; %.1f MB of log; opened in %.0f ms; "
                        + "%d pings lost%s%n", setup.store().name().toLowerCase(Locale.ROOT), setup.label(),
                        trial.pingsWritten(), trial.logBytes() / 1e6, trial.openMillis(), trial.lost(),
                        trial.report().isEmpty() ? "" : " (" + trial.report() + ")");
                done.add(trial);
            }
            double[] opens = done.stream().mapToDouble(CrashRecovery.Trial::openMillis).sorted().toArray();
            rows.add(String.format(Locale.ROOT, "| %s | %s | %d | %.1f | %.0f | %.0f | %d |",
                    setup.store().name().toLowerCase(Locale.ROOT), setup.label(), done.get(0).pingsWritten(),
                    done.stream().mapToLong(CrashRecovery.Trial::logBytes).max().orElse(0) / 1e6,
                    opens[opens.length / 2], opens[opens.length - 1],
                    done.stream().mapToLong(CrashRecovery.Trial::lost).max().orElse(0)));
        }
        out.println();
        out.println(RECOVERY_HEAD);
        rows.forEach(out::println);
    }

    private static void requireEmpty(Path dir) throws IOException {
        if (Files.isDirectory(dir)) {
            try (Stream<Path> entries = Files.list(dir)) {
                if (entries.findAny().isPresent()) {
                    throw new IllegalArgumentException("--dir must be new or empty: " + dir);
                }
            }
        } else if (Files.exists(dir)) {
            throw new IllegalArgumentException("--dir is a file: " + dir);
        }
    }

        private static double speedOf(Map<String, String> options) {
        double speed;
        try {
            speed = Double.parseDouble(options.getOrDefault("speed", "0"));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--speed must be a number");
        }
        if (!(speed >= 0) || Double.isInfinite(speed)) {
            throw new IllegalArgumentException("--speed must be 0 (as fast as possible) or positive");
        }
        return speed;
    }

    static void details(ReplayRun.Result r, PrintStream out) {
        String store = r.store().name().toLowerCase(Locale.ROOT);
        String speed = speed(r.speed());
        out.printf(Locale.ROOT, "%s at %s: %d snapshots, %d pings in %.1f s (%.0f pings/s)%s%n", store, speed,
                r.snapshots(), r.pings(), r.seconds(), r.pingsPerSecond(), r.keptUp() ? "" : ", FELL BEHIND the feed");
        out.println("  write per snapshot, p50 / p99 / max: " + r.writes().summary());
        out.println("  bus track over an hour, p50 / p99 / max: " + r.tracks().summary() + " (" + r.trackPings()
                + " pings in all)");
        out.println("  route over 15 minutes, p50 / p99 / max: " + r.routes().summary() + " (" + r.routePings()
                + " pings in all)");
        out.println("  on disk: " + (r.diskBytes() < 0 ? "-" : String.format(Locale.ROOT, "%.1f MB",
                r.diskBytes() / 1e6)));
        if (!r.engine().isEmpty()) {
            out.println("  engine: " + r.engine());
        }
    }

    /** Sediment's block cache in bytes from --block-cache-mb, or -1 for its default. */
    private static long blockCacheBytes(Map<String, String> options) {
        return options.containsKey("block-cache-mb") ? number(options, "block-cache-mb", 0) << 20 : -1;
    }

    /** The store's name for a table row, with Sediment's block cache when it was set. */
    static String label(StoreKind kind, Map<String, String> options) {
        String name = kind.name().toLowerCase(Locale.ROOT);
        return kind == StoreKind.SEDIMENT && options.containsKey("block-cache-mb")
                ? name + ", " + number(options, "block-cache-mb", 0) + " MB block cache" : name;
    }

    /** One row of {@link #TABLE_HEAD}'s table. */
    static String row(ReplayRun.Result r, String label) {
        return String.format(Locale.ROOT, "| %s | %s | %.0f | %s | %s / %s | %s / %s | %s / %s | %s |",
                label, speed(r.speed()),
                r.pingsPerSecond(), r.keptUp() ? "yes" : "no", Latencies.micros(r.writes().percentile(0.5)),
                Latencies.micros(r.writes().percentile(0.99)), Latencies.micros(r.tracks().percentile(0.5)),
                Latencies.micros(r.tracks().percentile(0.99)), Latencies.micros(r.routes().percentile(0.5)),
                Latencies.micros(r.routes().percentile(0.99)),
                r.diskBytes() < 0 ? "-" : String.format(Locale.ROOT, "%.1f", r.diskBytes() / 1e6));
    }

    /** "max" for speed 0, else "10x" or "2.5x". */
    static String speed(double speed) {
        if (speed == 0) {
            return "max";
        }
        return (speed == Math.rint(speed) ? String.valueOf((long) speed) : String.valueOf(speed)) + "x";
    }

    static Map<String, String> options(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--") || i + 1 >= args.length) {
                throw new IllegalArgumentException("options come as --name value: " + arg);
            }
            options.put(arg.substring(2), args[++i]);
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("--" + name + " is needed");
        }
        return value;
    }

    private static long number(Map<String, String> options, String name, long fallback) {
        String value = options.get(name);
        if (value == null) {
            return fallback;
        }
        try {
            long number = Long.parseLong(value);
            if (number < 0 || number > Integer.MAX_VALUE) {
                throw new NumberFormatException();
            }
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--" + name + " must be a whole number from 0 up");
        }
    }
}
