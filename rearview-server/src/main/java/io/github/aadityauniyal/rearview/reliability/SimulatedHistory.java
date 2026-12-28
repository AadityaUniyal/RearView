package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.IngestResult;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Past days of a simulated city, run through the real pipeline: each day's messy feed is polled every ten seconds,
 * ingested and summarized hour by hour, so the API and the web app have history to show without a feed.
 *
 * <p>Every day's arrivals and summaries are kept. Only the last day's pings are, as the others would fill memory
 * and nothing reads old pings but the replay of a single trip.
 */
public final class SimulatedHistory {

    /** What was made. */
    public record Result(int days, long pings, long hours) {
    }

    private static final int POLL_SECONDS = 10;

    private SimulatedHistory() {
    }

    /**
     * Simulates the {@code days} service days up to and including {@code lastDay}.
     *
     * @param city  the simulated city, with its time zone
     * @param pings where the last day's pings go
     * @param store where every day's arrivals and hourly summaries go
     */
    public static Result run(StaticGtfs city, int feed, int days, LocalDate lastDay, long seed, PingStore pings,
            ReliabilityStore store) throws IOException {
        if (days < 0) {
            throw new IllegalArgumentException("days must not be negative");
        }
        ZoneId zone = city.timezone().orElseThrow(() -> new IllegalArgumentException("the city needs a time zone"));
        long stored = 0;
        long hours = 0;
        for (int d = days - 1; d >= 0; d--) {
            LocalDate date = lastDay.minusDays(d);
            FeedSimulator simulator = new FeedSimulator(city,
                    SimulationOptions.messy(seed + date.toEpochDay(), SimulationOptions.serviceDay(date, zone)));
            PingStore day = d == 0 ? pings : new MemoryPingStore();
            Ingester ingester = new Ingester(day, feed);
            long first = simulator.firstDeparture();
            long last = simulator.lastArrival();
            for (long t = first - 60; t <= last + 120; t += POLL_SECONDS) {
                IngestResult result = ingester.ingest(Instant.ofEpochSecond(t), simulator.snapshotAt(t));
                if (d == 0) {
                    stored += result.written();
                }
            }
            HourlySummarizer summarizer = HourlySummarizer.withDefaults(feed, day, store, () -> city);
            hours += summarizer.finishDueHours(Instant.ofEpochSecond(last + 3 * 3600), first * 1000).size();
        }
        return new Result(days, stored, hours);
    }
}
