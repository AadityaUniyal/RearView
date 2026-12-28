package io.github.aadityauniyal.rearview;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.gtfs.GtfsReader;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.health.FeedHealth;
import io.github.aadityauniyal.rearview.health.FeedHealthMeter;
import io.github.aadityauniyal.rearview.poll.FeedPoller;
import io.github.aadityauniyal.rearview.poll.PollingService;
import io.github.aadityauniyal.rearview.poll.SimulatedFeedSource;
import io.github.aadityauniyal.rearview.poll.SnapshotListener;
import io.github.aadityauniyal.rearview.record.RecordingReader;
import io.github.aadityauniyal.rearview.record.SnapshotRecorder;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Command line entry point, until the server and admin pages exist.
 *
 * <pre>
 * simulate        [--seed N] [--date YYYY-MM-DD] [--zone ZONE] [--from HH:MM] [--hours H]
 *                 [--poll-seconds S] [--clean] [--record DIR]
 *     Polls a simulated city's feed in simulated time, as fast as it can, and prints its health.
 * poll-simulated  [--seconds N] [--seed N] [--record DIR]
 *     Runs the real poller against the simulator on the wall clock for N seconds.
 * report          --recordings DIR --feed ID [--gtfs ZIP]
 *     Prints the health of a recorded feed.
 * </pre>
 */
public final class Main {

    static final String SIMULATED_FEED = "simulated";

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0) {
            err.println(usage());
            return 2;
        }
        try {
            Map<String, String> options = options(args);
            switch (args[0]) {
                case "simulate" -> simulate(options, out);
                case "poll-simulated" -> pollSimulated(options, out);
                case "report" -> report(options, out);
                default -> {
                    err.println("unknown command: " + args[0]);
                    err.println(usage());
                    return 2;
                }
            }
            return 0;
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.println(usage());
            return 2;
        } catch (IOException e) {
            err.println("failed: " + e.getMessage());
            return 1;
        }
    }

    private static String usage() {
        return "usage: simulate [--seed N] [--date YYYY-MM-DD] [--zone ZONE] [--from HH:MM] [--hours H] "
                + "[--poll-seconds S] [--clean] [--record DIR]\n"
                + "       poll-simulated [--seconds N] [--seed N] [--record DIR]\n"
                + "       report --recordings DIR --feed ID [--gtfs ZIP]";
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("unexpected argument: " + arg);
            }
            if (arg.equals("--clean")) {
                options.put("clean", "true");
            } else if (i + 1 < args.length) {
                options.put(arg.substring(2), args[++i]);
            } else {
                throw new IllegalArgumentException(arg + " needs a value");
            }
        }
        return options;
    }

    private static long number(Map<String, String> options, String name, long fallback) {
        String value = options.get(name);
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--" + name + " must be a whole number: " + value);
        }
    }

    private static StaticGtfs simulatedCity(long seed) {
        return SyntheticCity.generate(seed, 28.61, 77.21, 6, 16, 8, 5, 23);
    }

    private static void simulate(Map<String, String> options, PrintStream out) throws IOException {
        long seed = number(options, "seed", 1);
        ZoneId zone = ZoneId.of(options.getOrDefault("zone", "Asia/Kolkata"));
        LocalDate date = LocalDate.parse(options.getOrDefault("date", "2026-03-02"));
        LocalTime from = LocalTime.parse(options.getOrDefault("from", "07:00"));
        long hours = number(options, "hours", 2);
        long poll = number(options, "poll-seconds", 10);
        if (hours < 1 || hours > 24 || poll < 1) {
            throw new IllegalArgumentException("--hours must be 1 to 24 and --poll-seconds at least 1");
        }
        long day = SimulationOptions.serviceDay(date, zone);
        SimulationOptions settings = options.containsKey("clean") ? SimulationOptions.clean(seed, day)
                : SimulationOptions.messy(seed, day);
        StaticGtfs city = simulatedCity(seed);
        FeedSimulator simulator = new FeedSimulator(city, settings);
        Optional<SnapshotRecorder> recorder = Optional.ofNullable(options.get("record")).map(Path::of)
                .map(SnapshotRecorder::new);
        FeedHealthMeter meter = new FeedHealthMeter();
        long start = day + from.toSecondOfDay();
        for (long t = start; t < start + hours * 3600; t += poll) {
            byte[] bytes = simulator.snapshotAt(t);
            meter.add(Instant.ofEpochSecond(t), bytes);
            if (recorder.isPresent()) {
                recorder.get().onSnapshot(simulatedFeed(), Instant.ofEpochSecond(t), bytes);
            }
        }
        out.printf("Simulated city: %d routes, %d stops, %d trips, %d vehicles%n", city.routes().size(),
                city.stops().size(), city.trips().size(), simulator.vehicles());
        out.printf("Faults set: %.0f%% lost reports, %.0f%% listed twice, %.0f%% vehicles without trip, "
                        + "%.0f%% no GPS fix, clocks off by %.0f s (1 sd)%n%n",
                settings.gapRate() * 100, settings.duplicateRate() * 100, settings.missingTripRate() * 100,
                settings.noFixRate() * 100, settings.clockSkewSeconds());
        out.print(meter.result(Optional.of(city)).toText());
        recorder.ifPresent(r -> out.println("\nRecorded to " + r.feedDirectory(SIMULATED_FEED)));
    }

    private static void pollSimulated(Map<String, String> options, PrintStream out) {
        long seconds = number(options, "seconds", 30);
        long seed = number(options, "seed", 1);
        if (seconds < 1 || seconds > 24 * 3600) {
            throw new IllegalArgumentException("--seconds must be 1 to 86400");
        }
        long day = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"));
        StaticGtfs city = simulatedCity(seed);
        FeedSimulator simulator = new FeedSimulator(city, SimulationOptions.messy(seed, day));
        // The simulated day runs on the wall clock, starting at 08:00.
        Clock wall = Clock.systemUTC();
        Clock simulated = Clock.offset(wall, Duration.between(wall.instant(),
                Instant.ofEpochSecond(day + 8 * 3600)));
        FeedHealthMeter meter = new FeedHealthMeter();
        Optional<SnapshotRecorder> recorder = Optional.ofNullable(options.get("record")).map(Path::of)
                .map(SnapshotRecorder::new);
        SnapshotListener listener = new SnapshotListener() {
            @Override
            public void onSnapshot(Feed feed, Instant fetchedAt, byte[] bytes) {
                synchronized (meter) {
                    meter.add(fetchedAt, bytes);
                }
                recorder.ifPresent(r -> r.onSnapshot(feed, fetchedAt, bytes));
            }

            @Override
            public void onFailure(Feed feed, Instant failedAt, Exception error) {
                out.println("poll failed: " + error.getMessage());
            }
        };
        FeedPoller poller = new FeedPoller(simulatedFeed(), new SimulatedFeedSource(simulator, simulated), listener,
                simulated);
        try (PollingService service = new PollingService(1, simulated)) {
            service.start(poller);
            Thread.sleep(seconds * 1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        out.printf("Polled the simulator every %d s for %d s: %d requests%n%n",
                simulatedFeed().pollInterval().toSeconds(), seconds, poller.requests());
        synchronized (meter) {
            out.print(meter.result(Optional.of(city)).toText());
        }
    }

    private static void report(Map<String, String> options, PrintStream out) throws IOException {
        String recordings = options.get("recordings");
        String feed = options.get("feed");
        if (recordings == null || feed == null) {
            throw new IllegalArgumentException("report needs --recordings and --feed");
        }
        Optional<StaticGtfs> gtfs = Optional.empty();
        if (options.containsKey("gtfs")) {
            gtfs = Optional.of(new GtfsReader().read(Path.of(options.get("gtfs"))));
        }
        FeedHealthMeter meter = new FeedHealthMeter();
        SnapshotRecorder layout = new SnapshotRecorder(Path.of(recordings));
        // The feed id is checked by building a Feed, so it cannot point outside the recordings directory.
        Feed checked = new Feed(feed, "-", "-", URI.create("https://example.org/"), URI.create("https://example.org/"),
                KeyPlacement.NONE, "", Feed.MIN_POLL_INTERVAL, "", FeedStatus.PAUSED);
        RecordingReader.Result result = RecordingReader.readFeed(layout.feedDirectory(checked.id()),
                s -> meter.add(s.fetchedAt(), s.bytes()));
        out.printf("Read %d snapshots of %s%s%n%n", result.snapshots(), feed,
                result.damaged() > 0 ? " (" + result.damaged() + " files with a damaged tail)" : "");
        FeedHealth health = meter.result(gtfs);
        out.print(health.toText());
    }

    private static Feed simulatedFeed() {
        return new Feed(SIMULATED_FEED, "Simulated City", "RearView simulator",
                URI.create("http://localhost/simulated/gtfs.zip"), URI.create("http://localhost/simulated/vp.pb"),
                KeyPlacement.NONE, "", Duration.ofSeconds(10), "Generated data; no licence applies.",
                FeedStatus.ACTIVE);
    }
}
