package io.github.aadityauniyal.rearview.bench;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.record.SnapshotRecorder;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.stream.Stream;

/**
 * A recorded feed made by the simulator, in the recorder's own format, so every store replays the very same
 * bytes. The simulator gives a city of any size with the faults live feeds show; recordings of a real feed, once
 * there are some, replay the same way.
 *
 * @param seed           fixes the city and the feed's faults
 * @param routes         routes in the city
 * @param stopsPerRoute  stops on each route, 500 m apart
 * @param headwayMinutes minutes between trips in each direction
 * @param date           the service date
 * @param zone           the city's time zone
 * @param fromHour       the hour, in the city's time, the recording starts
 * @param hours          how many hours it lasts
 * @param pollSeconds    seconds between two fetches of the feed
 */
public record Workload(long seed, int routes, int stopsPerRoute, int headwayMinutes, LocalDate date, ZoneId zone,
        int fromHour, int hours, int pollSeconds) {

    /** The feed id recordings are made under. */
    public static final String FEED_ID = "bench";

    public Workload {
        if (routes < 1 || stopsPerRoute < 2 || headwayMinutes < 1) {
            throw new IllegalArgumentException("a city needs a route, two stops on it and a headway of a minute or more");
        }
        if (fromHour < 0 || hours < 1 || fromHour + hours > 24) {
            throw new IllegalArgumentException("the recording must fit in one day: --from 0 to 23 and --hours 1 or more");
        }
        if (pollSeconds < Feed.MIN_POLL_INTERVAL.toSeconds()) {
            throw new IllegalArgumentException("--poll-seconds must be " + Feed.MIN_POLL_INTERVAL.toSeconds()
                    + " or more, as for any feed");
        }
    }

    /** About the size of a large Indian city's bus network: some 300 routes, buses every 10 minutes each way. */
    public static Workload city(long seed) {
        return new Workload(seed, 300, 40, 10, LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"), 7, 2, 10);
    }

    /**
     * What was recorded.
     *
     * @param vehicles buses needed to run the simulated timetable
     * @param bytes    the recordings' size on disk
     */
    public record Recorded(long snapshots, int vehicles, long bytes, Path feedDirectory) {
    }

    /** Records the feed into {@code root}/{@value #FEED_ID}, which must not hold a recording yet. */
    public Recorded record(Path root) throws IOException {
        SnapshotRecorder recorder = new SnapshotRecorder(root);
        Path directory = recorder.feedDirectory(FEED_ID);
        if (Files.exists(directory)) {
            throw new IllegalArgumentException(directory + " already holds a recording; give an empty --out");
        }
        // Service runs an hour either side of the recording, so it starts and ends with buses on the road.
        StaticGtfs city = SyntheticCity.generate(seed, 28.61, 77.21, routes, stopsPerRoute, headwayMinutes,
                Math.max(0, fromHour - 1), Math.min(24, fromHour + hours + 1));
        long day = SimulationOptions.serviceDay(date, zone);
        FeedSimulator simulator = new FeedSimulator(city, SimulationOptions.messy(seed, day));
        Feed feed = feed(pollSeconds);
        long start = day + fromHour * 3600L;
        long snapshots = 0;
        try {
            for (long t = start; t < start + hours * 3600L; t += pollSeconds) {
                recorder.onSnapshot(feed, Instant.ofEpochSecond(t), simulator.snapshotAt(t));
                snapshots++;
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return new Recorded(snapshots, simulator.vehicles(), size(directory), directory);
    }

    static Feed feed(int pollSeconds) {
        return new Feed(FEED_ID, "Benchmark city", "RearView simulator", URI.create("http://localhost/bench/gtfs.zip"),
                URI.create("http://localhost/bench/vp.pb"), KeyPlacement.NONE, "", Duration.ofSeconds(pollSeconds),
                "Generated data; no licence applies.", FeedStatus.ACTIVE);
    }

    /** Bytes of every file under {@code directory}. */
    static long size(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile).mapToLong(file -> {
                try {
                    return Files.size(file);
                } catch (IOException e) {
                    // A file a store removed while it was being counted.
                    return 0;
                }
            }).sum();
        }
    }
}
