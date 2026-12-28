package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import java.time.Clock;

/** The simulator as a feed: each fetch returns the snapshot for the clock's current second. */
public final class SimulatedFeedSource implements FeedSource {

    private final FeedSimulator simulator;
    private final Clock clock;

    public SimulatedFeedSource(FeedSimulator simulator, Clock clock) {
        this.simulator = simulator;
        this.clock = clock;
    }

    @Override
    public byte[] fetch() {
        return simulator.snapshotAt(clock.instant().getEpochSecond());
    }
}
