package io.github.aadityauniyal.rearview;

import io.github.aadityauniyal.rearview.admin.AdminAccounts;
import io.github.aadityauniyal.rearview.admin.FeedKeys;
import io.github.aadityauniyal.rearview.admin.FeedRegistry;
import io.github.aadityauniyal.rearview.admin.FirstAdmin;
import io.github.aadityauniyal.rearview.admin.MasterKey;
import io.github.aadityauniyal.rearview.admin.PasswordHasher;
import io.github.aadityauniyal.rearview.admin.Prompt;
import io.github.aadityauniyal.rearview.admin.SealedFeedKeys;
import io.github.aadityauniyal.rearview.admin.SedimentAccountStore;
import io.github.aadityauniyal.rearview.admin.SedimentFeedStore;
import io.github.aadityauniyal.rearview.admin.SignInThrottle;
import io.github.aadityauniyal.rearview.api.Cities;
import io.github.aadityauniyal.rearview.api.City;
import io.github.aadityauniyal.rearview.api.Engine;
import io.github.aadityauniyal.rearview.api.LiveFeedRunner;
import io.github.aadityauniyal.rearview.api.RearViewApplication;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.core.SedimentPingStore;
import io.github.aadityauniyal.rearview.core.SedimentReliabilityStore;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.gtfs.GtfsReader;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.health.FeedHealth;
import io.github.aadityauniyal.rearview.health.FeedHealthMeter;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import io.github.aadityauniyal.rearview.ingest.Replayer;
import io.github.aadityauniyal.rearview.poll.FeedPoller;
import io.github.aadityauniyal.rearview.poll.PollingService;
import io.github.aadityauniyal.rearview.poll.SimulatedCitySource;
import io.github.aadityauniyal.rearview.poll.SimulatedFeedSource;
import io.github.aadityauniyal.rearview.poll.SnapshotListener;
import io.github.aadityauniyal.rearview.record.RecordingReader;
import io.github.aadityauniyal.rearview.record.SnapshotRecorder;
import io.github.aadityauniyal.rearview.reliability.ArrivalCheck;
import io.github.aadityauniyal.rearview.reliability.LiveReliability;
import io.github.aadityauniyal.rearview.reliability.SimulatedHistory;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulatedDays;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.SyncMode;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;

/**
 * Command line entry point: the web server, and tools for working with feeds and recordings.
 *
 * <pre>
 * serve           [--port N] [--store DIR] [--simulated] [--seed N] [--days N]
 *     Runs the web server, the REST API under /api, until it is stopped. The port defaults to 8080. With
 *     --store its data, admin accounts included, is kept in a Sediment engine in DIR; with no admin there yet it
 *     asks for the first at the console. With --simulated it serves a made-up city, "sim", so the API can be
 *     tried without a feed: its last --days days (2 unless given, at most 28) are run through ingest and
 *     reliability first, and then its feed is polled on the wall clock while the server runs. Without --store
 *     the simulated city is kept in a temporary directory removed when the server stops.
 * create-admin    --store DIR [--name NAME]
 *     Adds an admin to a store no server is using, reading the password at the console.
 * simulate        [--seed N] [--date YYYY-MM-DD] [--zone ZONE] [--from HH:MM] [--hours H]
 *                 [--poll-seconds S] [--clean] [--record DIR]
 *     Polls a simulated city's feed in simulated time, as fast as it can, and prints its health.
 * poll-simulated  [--seconds N] [--seed N] [--record DIR]
 *     Runs the real poller against the simulator on the wall clock for N seconds.
 * report          --recordings DIR --feed ID [--gtfs ZIP]
 *     Prints the health of a recorded feed.
 * replay          --recordings DIR --feed ID --store DIR [--feed-number N] [--speed X]
 *     Replays a recorded feed into a Sediment store; speed 0 is as fast as possible.
 * track           --store DIR --vehicle ID [--feed-number N] [--limit N]
 *     Prints a vehicle's stored pings.
 * check-arrivals  [--seed N] [--clean] [--no-skew] [--poll-seconds N]
 *     Runs a simulated day through ingest and reliability and measures arrivals and waits against the truth.
 * </pre>
 */
public final class Main {

    static final String SIMULATED_FEED = "simulated";
    static final String SIMULATED_CITY = "sim";
    static final int SIMULATED_FEED_NUMBER = 1;
    static final int MAX_SIMULATED_DAYS = 28;
    /** Threads polling the feeds admins add; a slow feed holds one for at most its timeout. */
    static final int FEED_THREADS = 4;
    private static final ZoneId SIMULATED_ZONE = ZoneId.of("Asia/Kolkata");

    private Main() {
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("serve")) {
            int code = serve(args, System.err);
            if (code != 0) {
                System.exit(code);
            }
            // The web server's threads keep the JVM running until it is stopped.
            return;
        }
        System.exit(run(args, System.out, System.err));
    }

    /** Starts the web server and returns while it runs; nonzero if it could not start. */
    static int serve(String[] args, PrintStream err) {
        return start(args, err).code();
    }

    /** What starting the server gave: its context while it runs, or the code it could not start with. */
    record Started(int code, Optional<ConfigurableApplicationContext> context) {
    }

    static Started start(String[] args, PrintStream err) {
        Map<String, String> environment;
        try {
            environment = DotEnv.withFile(System.getenv(), Path.of(".env"));
        } catch (IOException | IllegalArgumentException e) {
            err.println("cannot read .env: " + e.getMessage());
            return new Started(2, Optional.empty());
        }
        return start(args, err, Prompt.console(), environment);
    }

    /** As {@link #start(String[], PrintStream)}, with no environment, asking questions through {@code prompt}. */
    static Started start(String[] args, PrintStream err, Optional<Prompt> prompt) {
        return start(args, err, prompt, Map.of());
    }

    /**
     * As {@link #start(String[], PrintStream)}, asking any first-start questions through {@code prompt} and taking
     * the master key from {@code environment}.
     */
    static Started start(String[] args, PrintStream err, Optional<Prompt> prompt, Map<String, String> environment) {
        int port;
        Optional<Path> store;
        Optional<StaticGtfs> simulated;
        int days;
        long seed;
        Optional<MasterKey> master;
        try {
            master = MasterKey.from(environment);
            Map<String, String> options = options(args);
            for (String name : options.keySet()) {
                if (!Set.of("port", "store", "simulated", "seed", "days").contains(name)) {
                    throw new IllegalArgumentException("serve does not take --" + name);
                }
            }
            long value = number(options, "port", 8080);
            if (value < 0 || value > 65_535) {
                throw new IllegalArgumentException("--port must be 0 to 65535: " + value);
            }
            port = (int) value;
            store = Optional.ofNullable(options.get("store")).map(Path::of);
            for (String name : List.of("seed", "days")) {
                if (options.containsKey(name) && !options.containsKey("simulated")) {
                    throw new IllegalArgumentException("--" + name + " is for --simulated");
                }
            }
            long daysValue = number(options, "days", 2);
            if (daysValue < 0 || daysValue > MAX_SIMULATED_DAYS) {
                throw new IllegalArgumentException("--days must be 0 to " + MAX_SIMULATED_DAYS + ": " + daysValue);
            }
            days = (int) daysValue;
            seed = number(options, "seed", 1);
            simulated = options.containsKey("simulated")
                    ? Optional.of(simulatedCity(seed).withTimezone(SIMULATED_ZONE))
                    : Optional.empty();
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.println(usage());
            return new Started(2, Optional.empty());
        }
        Shutdown shutdown = new Shutdown(err);
        ConfigurableApplicationContext context = null;
        try {
            Sediment engine = null;
            if (store.isPresent()) {
                engine = Sediment.open(store.get(), Options.defaults());
                shutdown.add(engine::close);
            } else if (simulated.isPresent()) {
                // A throwaway engine: the simulated city is made again at every start, so it need not survive a
                // crash, and the directory goes when the server stops.
                Path directory = Files.createTempDirectory("rearview-sim-");
                shutdown.add(() -> deleteTree(directory));
                engine = Sediment.open(directory, Options.defaults().withSyncMode(SyncMode.NONE));
                shutdown.add(engine::close);
                err.println("storing the simulated city in " + directory);
            }
            context = RearViewApplication.start(port);
            context.addApplicationListener(event -> {
                if (event instanceof ContextClosedEvent) {
                    shutdown.run();
                }
            });
            AdminAccounts accounts = context.getBean(AdminAccounts.class);
            if (engine != null) {
                Engine engines = context.getBean(Engine.class);
                engines.use(engine);
                shutdown.add(engines::clear);
                accounts.use(new SedimentAccountStore(engine));
            }
            FeedRegistry feeds = context.getBean(FeedRegistry.class);
            if (simulated.isPresent()) {
                feeds.reserveSlug(SIMULATED_CITY);
                serveSimulatedCity(context, simulated.get(), engine, shutdown, days, seed, err);
            }
            if (engine != null) {
                LiveFeedRunner runner = new LiveFeedRunner(context.getBean(Cities.class), new SedimentPingStore(engine),
                        new SedimentReliabilityStore(engine), Clock.systemUTC(), LiveFeedRunner.http(), FEED_THREADS,
                        LiveFeedRunner.TIMETABLE_RETRY, LiveFeedRunner.SUMMARIZE_EVERY);
                shutdown.add(runner::close);
                FeedKeys keys;
                if (master.isPresent()) {
                    keys = new SealedFeedKeys(engine, master.get());
                } else {
                    keys = FeedKeys.WITHOUT_MASTER_KEY;
                    err.println("No " + MasterKey.VARIABLE + " is set, so feed keys cannot be kept and feeds that need "
                            + "one will wait. Make one with new-master-key and put it in the environment or .env.");
                }
                feeds.use(new SedimentFeedStore(engine, FeedRegistry.FIRST_NUMBER), keys, runner);
                err.println("serving " + feeds.all().size() + " feed(s) added by admins");
            }
            firstAdmin(accounts, prompt, store, err);
            return new Started(0, Optional.of(context));
        } catch (RuntimeException | IOException e) {
            err.println("failed to start the server: " + e.getMessage());
            if (context != null) {
                context.close();
            } else {
                shutdown.run();
            }
            return new Started(1, Optional.empty());
        }
    }

    /** What to undo when the server stops, undone last first. */
    private static final class Shutdown {

        interface Step {
            void run() throws Exception;
        }

        private final Deque<Step> steps = new ArrayDeque<>();
        private final PrintStream err;

        Shutdown(PrintStream err) {
            this.err = err;
        }

        synchronized void add(Step step) {
            steps.push(step);
        }

        synchronized void run() {
            while (!steps.isEmpty()) {
                try {
                    steps.pop().run();
                } catch (Exception e) {
                    err.println("while stopping: " + e.getMessage());
                }
            }
        }
    }

    /** With no admin yet, asks for the first at the console, or says how to make one. */
    private static void firstAdmin(AdminAccounts accounts, Optional<Prompt> prompt, Optional<Path> store,
            PrintStream err) throws IOException {
        if (!accounts.isEmpty()) {
            return;
        }
        if (prompt.isEmpty()) {
            err.println("No admin exists yet, so no one can sign in to manage feeds. Start the server from a console "
                    + "to create the first admin" + (store.isPresent()
                            ? ", or stop it and run: create-admin --store " + store.get() + " --name NAME"
                            : "") + ".");
            return;
        }
        err.println("No admin exists yet. Create the first one; it can then sign in to manage feeds.");
        FirstAdmin.create(accounts, prompt.get(), Optional.empty(), err);
    }

    /**
     * Fills the simulated city's last days of history, then polls it on the wall clock for as long as the server
     * runs, so its history, its buses' tracks and its live view all have something to show.
     */
    private static void serveSimulatedCity(ConfigurableApplicationContext context, StaticGtfs gtfs, Sediment engine,
            Shutdown shutdown, int days, long seed, PrintStream err) throws IOException {
        SimulatedDays simulated = new SimulatedDays(gtfs, seed);
        Clock wall = Clock.systemUTC();
        LatestPositions live = new LatestPositions(SIMULATED_FEED_NUMBER);
        PingStore pings = live.watching(new SedimentPingStore(engine));
        ReliabilityStore reliability = new SedimentReliabilityStore(engine);
        LocalDate lastDay = simulated.serviceDayAt(wall.instant()).minusDays(1);
        err.println("simulating " + days + " day(s) of the simulated city up to " + lastDay);
        SimulatedHistory.Result made = SimulatedHistory.run(gtfs, SIMULATED_FEED_NUMBER, days, lastDay, seed, pings,
                reliability);
        err.println("simulated " + made.hours() + " hours; serving city \"" + SIMULATED_CITY + "\"");

        // Today's hours are summarized as the day goes, as for a feed an admin adds.
        LiveReliability figures = new LiveReliability(SIMULATED_FEED_NUMBER, pings, reliability, () -> gtfs, wall);
        figures.start();
        Ingester ingester = new Ingester(pings, SIMULATED_FEED_NUMBER, figures.lateHours());
        SnapshotListener listener = new SnapshotListener() {
            @Override
            public void onSnapshot(Feed feed, Instant fetchedAt, byte[] bytes) {
                try {
                    ingester.ingest(fetchedAt, bytes);
                    figures.snapshotStored(fetchedAt);
                } catch (IOException | RuntimeException e) {
                    err.println("could not store a simulated snapshot: " + e.getMessage());
                }
            }

            @Override
            public void onFailure(Feed feed, Instant failedAt, Exception error) {
                err.println("simulated poll failed: " + error.getMessage());
            }
        };
        PollingService polling = new PollingService(1, wall);
        shutdown.add(polling::close);
        ScheduledExecutorService summarizing = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "simulated-hour-summarizer");
            thread.setDaemon(true);
            return thread;
        });
        shutdown.add(summarizing::shutdownNow);
        summarizing.scheduleWithFixedDelay(() -> {
            try {
                figures.run();
            } catch (IOException | RuntimeException e) {
                err.println("summarizing the simulated city's hours failed: " + e.getMessage());
            }
        }, 1, 1, TimeUnit.MINUTES);
        context.getBean(Cities.class).add(new City(SIMULATED_CITY, "Simulated city", SIMULATED_FEED_NUMBER,
                () -> gtfs, pings, reliability, live, new City.Credit("",
                        "Simulated: made-up buses, timetable and positions for trying RearView, not any real "
                                + "city's.")));
        polling.start(new FeedPoller(simulatedFeed(), new SimulatedCitySource(simulated, wall), listener, wall));
    }

    /** Creates an admin in a store no server is using, asking for the password at the console. */
    static int createAdmin(Map<String, String> options, Optional<Prompt> prompt, PrintStream err)
            throws IOException {
        if (!options.containsKey("store")) {
            throw new IllegalArgumentException("--store is needed");
        }
        if (prompt.isEmpty()) {
            err.println("create-admin reads the password at a console, never from an argument; run it in a terminal");
            return 2;
        }
        try (Sediment engine = Sediment.open(Path.of(options.get("store")), Options.defaults())) {
            AdminAccounts accounts = new AdminAccounts(new PasswordHasher(), new SignInThrottle(Clock.systemUTC()));
            accounts.use(new SedimentAccountStore(engine));
            return FirstAdmin.create(accounts, prompt.get(), Optional.ofNullable(options.get("name")), err) ? 0 : 1;
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0) {
            err.println(usage());
            return 2;
        }
        try {
            Map<String, String> options = options(args);
            switch (args[0]) {
                case "serve" -> {
                    return serve(args, err);
                }
                case "simulate" -> simulate(options, out);
                case "poll-simulated" -> pollSimulated(options, out);
                case "report" -> report(options, out);
                case "replay" -> replay(options, out);
                case "track" -> track(options, out);
                case "check-arrivals" -> checkArrivals(options, out);
                case "create-admin" -> {
                    return createAdmin(options, Prompt.console(), err);
                }
                case "new-master-key" -> {
                    out.println(MasterKey.VARIABLE + "=" + MasterKey.generate());
                    err.println("Put this line in the server's environment or its .env file, and keep a copy "
                            + "somewhere safe: without it the stored feed keys cannot be read.");
                }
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
        return "usage: serve [--port N] [--store DIR] [--simulated] [--seed N] [--days N]\n"
                + "       create-admin --store DIR [--name NAME]\n"
                + "       new-master-key\n"
                + "       simulate [--seed N] [--date YYYY-MM-DD] [--zone ZONE] [--from HH:MM] [--hours H] "
                + "[--poll-seconds S] [--clean] [--record DIR]\n"
                + "       poll-simulated [--seconds N] [--seed N] [--record DIR]\n"
                + "       report --recordings DIR --feed ID [--gtfs ZIP]\n"
                + "       replay --recordings DIR --feed ID --store DIR [--feed-number N] [--speed X]\n"
                + "       track --store DIR --vehicle ID [--feed-number N] [--limit N]\n"
                + "       check-arrivals [--seed N] [--clean] [--no-skew] [--poll-seconds N]";
    }

    /** Options that take no value. */
    private static final Set<String> FLAGS = Set.of("clean", "no-skew", "simulated");

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("unexpected argument: " + arg);
            }
            if (FLAGS.contains(arg.substring(2))) {
                options.put(arg.substring(2), "true");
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

    /** Runs a simulated day through ingest and reliability and measures the result against the true arrivals. */
    private static void checkArrivals(Map<String, String> options, PrintStream out) throws IOException {
        long seed = number(options, "seed", 1);
        long poll = number(options, "poll-seconds", 10);
        if (poll < 1 || poll > 600) {
            throw new IllegalArgumentException("--poll-seconds must be 1 to 600");
        }
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        long day = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), zone);
        SimulationOptions settings = options.containsKey("clean") ? SimulationOptions.clean(seed, day)
                : SimulationOptions.messy(seed, day);
        if (options.containsKey("no-skew")) {
            settings = new SimulationOptions(settings.seed(), settings.serviceDayStart(),
                    settings.pingIntervalSeconds(), settings.pingJitterSeconds(), settings.gapRate(),
                    settings.duplicateRate(), settings.missingTripRate(), settings.noFixRate(), 0,
                    settings.delaySeconds(), settings.runningTimeSpread());
        }
        StaticGtfs city = simulatedCity(seed).withTimezone(zone);
        out.printf("Simulated day: %d routes, %d stops, %d trips, polled every %d s, %s feed%s%n%n",
                city.routes().size(), city.stops().size(), city.trips().size(), poll,
                options.containsKey("clean") ? "clean" : "messy", options.containsKey("no-skew") ? " without clock skew"
                        : "");
        out.print(ArrivalCheck.run(city, settings, (int) poll).toText());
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
        Path feedDirectory = checkedFeedDirectory(options);
        Optional<StaticGtfs> gtfs = Optional.empty();
        if (options.containsKey("gtfs")) {
            gtfs = Optional.of(new GtfsReader().read(Path.of(options.get("gtfs"))));
        }
        FeedHealthMeter meter = new FeedHealthMeter();
        RecordingReader.Result result = RecordingReader.readFeed(feedDirectory,
                s -> meter.add(s.fetchedAt(), s.bytes()));
        out.printf("Read %d snapshots of %s%s%n%n", result.snapshots(), options.get("feed"),
                result.damaged() > 0 ? " (" + result.damaged() + " files with a damaged tail)" : "");
        FeedHealth health = meter.result(gtfs);
        out.print(health.toText());
    }

    /** The feed id is checked by building a Feed, so it cannot point outside the recordings directory. */
    private static Path checkedFeedDirectory(Map<String, String> options) {
        String recordings = options.get("recordings");
        String feed = options.get("feed");
        if (recordings == null || feed == null) {
            throw new IllegalArgumentException("--recordings and --feed are needed");
        }
        Feed checked = new Feed(feed, "-", "-", URI.create("https://example.org/"), URI.create("https://example.org/"),
                KeyPlacement.NONE, "", Feed.MIN_POLL_INTERVAL, "", FeedStatus.PAUSED);
        return new SnapshotRecorder(Path.of(recordings)).feedDirectory(checked.id());
    }

    private static int feedNumber(Map<String, String> options) {
        long number = number(options, "feed-number", 1);
        if (number < 0 || number > Ping.MAX_FEED) {
            throw new IllegalArgumentException("--feed-number must be 0 to 65535");
        }
        return (int) number;
    }

    private static Path store(Map<String, String> options) {
        String store = options.get("store");
        if (store == null) {
            throw new IllegalArgumentException("--store is needed");
        }
        return Path.of(store);
    }

    private static void replay(Map<String, String> options, PrintStream out) throws IOException {
        Path feedDirectory = checkedFeedDirectory(options);
        double speed;
        try {
            speed = Double.parseDouble(options.getOrDefault("speed", "0"));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--speed must be a number");
        }
        int feed = feedNumber(options);
        try (SedimentPingStore store = SedimentPingStore.open(store(options),
                Options.defaults().withSyncMode(SyncMode.NONE))) {
            Replayer replayer = new Replayer(new Ingester(store, feed), speed);
            RecordingReader.Result read = RecordingReader.readFeed(feedDirectory, s -> {
                try {
                    replayer.accept(s);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            store.sync();
            Replayer.Stats stats = replayer.stats();
            out.printf("Replayed %d snapshots (%d not GTFS-Realtime, %d damaged files) as feed %d in %.1f s%n",
                    stats.snapshots(), stats.unparseable(), read.damaged(), feed, stats.elapsed().toNanos() / 1e9);
            out.printf("Stored %d pings, skipped %d unchanged: %.0f pings per second%n", stats.written(),
                    stats.unchanged(), stats.pingsPerSecond());
            out.println("Engine: " + store.engine().stats());
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void track(Map<String, String> options, PrintStream out) throws IOException {
        String vehicle = options.get("vehicle");
        if (vehicle == null) {
            throw new IllegalArgumentException("--vehicle is needed");
        }
        long limit = number(options, "limit", 20);
        try (SedimentPingStore store = SedimentPingStore.open(store(options),
                Options.defaults())) {
            List<Ping> pings = store.vehicleTrack(feedNumber(options), vehicle, 0, Long.MAX_VALUE,
                    (int) Math.max(1, Math.min(limit, 100_000)));
            out.printf("%d pings of %s%n", pings.size(), vehicle);
            for (Ping ping : pings) {
                out.printf("%s  %.6f, %.6f  route %s  trip %s%n", Instant.ofEpochMilli(ping.timestampMillis()),
                        ping.latitude(), ping.longitude(), ping.routeId().isEmpty() ? "-" : ping.routeId(),
                        ping.tripId().isEmpty() ? "-" : ping.tripId());
            }
        }
    }

    private static Feed simulatedFeed() {
        return new Feed(SIMULATED_FEED, "Simulated City", "RearView simulator",
                URI.create("http://localhost/simulated/gtfs.zip"), URI.create("http://localhost/simulated/vp.pb"),
                KeyPlacement.NONE, "", Duration.ofSeconds(10), "Generated data; no licence applies.",
                FeedStatus.ACTIVE);
    }
}
