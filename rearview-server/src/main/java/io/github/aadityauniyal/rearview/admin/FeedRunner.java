package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.rearview.health.HealthWindow;
import java.util.List;
import java.util.Optional;

/** Polls the active feeds and serves their cities. */
public interface FeedRunner {

    /**
     * What a feed is doing, for its admin.
     *
     * @param state  a word or two, such as {@code polling}
     * @param detail what an admin may need to know, such as the last error; never a key
     */
    record RunState(String state, String detail) {
    }

    /** Starts polling a feed and serving its city. */
    void start(FeedSettings settings, Optional<Secret> key);

    /** Stops polling a feed and stops serving its city. Its stored data stays. */
    void stop(String feedId);

    RunState state(String feedId);

    /** How usable a feed's snapshots have been lately, newest period first; nothing for a feed not polled. */
    default List<HealthWindow.Period> health(String feedId) {
        return List.of();
    }

    /** For a server with no store: feeds are kept, but nothing is polled, as there is nowhere to put the data. */
    FeedRunner NONE = new FeedRunner() {
        @Override
        public void start(FeedSettings settings, Optional<Secret> key) {
        }

        @Override
        public void stop(String feedId) {
        }

        @Override
        public RunState state(String feedId) {
            return new RunState("not polled", "the server was started without --store, so it polls no feeds");
        }
    };
}
