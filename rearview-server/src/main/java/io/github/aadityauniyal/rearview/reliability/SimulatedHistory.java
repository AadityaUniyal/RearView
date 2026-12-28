package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulatedDays;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Past days of a simulated city, run through the real pipeline: each day's messy feed is polled every ten seconds,
 * ingested and summarized hour by hour, so the API and the web app have history to show without a feed.
 *
 * <p>The days go through one ingester and one summarizer in order, as a feed polled without a break would.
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
     * @param pings where every day's pings go
     * @param store where every day's arrivals and hourly summaries go
     */
    public static Result run(StaticGtfs city, int feed, int days, LocalDate lastDay, long seed, PingStore pings,
            ReliabilityStore store) throws IOException {
        if (days < 0) {
            throw new IllegalArgumentException("days must not be negative");
        }
        SimulatedDays simulated = new SimulatedDays(city, seed);
        Ingester ingester = new Ingester(pings, feed);
        HourlySummarizer summarizer = HourlySummarizer.withDefaults(feed, pings, store, () -> city);
        long stored = 0;
        long hours = 0;
        for (int d = days - 1; d >= 0; d--) {
            FeedSimulator simulator = simulated.day(lastDay.minusDays(d));
            long first = simulator.firstDeparture();
            long last = simulator.lastArrival();
            for (long t = first - 60; t <= last + 120; t += POLL_SECONDS) {
                stored += ingester.ingest(Instant.ofEpochSecond(t), simulator.snapshotAt(t)).written();
            }
            hours += summarizer.finishDueHours(Instant.ofEpochSecond(last + 3 * 3600), first * 1000).size();
        }
        return new Result(days, stored, hours);
    }
}
