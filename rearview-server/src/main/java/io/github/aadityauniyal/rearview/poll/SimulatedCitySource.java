package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulatedDays;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;

/**
 * The simulated city as a feed on a clock that runs on for days: each fetch returns the snapshot of the service
 * day running at that moment, so the feed does not go quiet after the first day's last trip.
 */
public final class SimulatedCitySource implements FeedSource {

    private final SimulatedDays days;
    private final Clock clock;
    private LocalDate date;
    private FeedSimulator simulator;

    public SimulatedCitySource(SimulatedDays days, Clock clock) {
        this.days = days;
        this.clock = clock;
    }

    @Override
    public synchronized byte[] fetch() {
        Instant now = clock.instant();
        LocalDate running = days.serviceDayAt(now);
        if (!running.equals(date)) {
            simulator = days.day(running);
            date = running;
        }
        return simulator.snapshotAt(now.getEpochSecond());
    }
}
