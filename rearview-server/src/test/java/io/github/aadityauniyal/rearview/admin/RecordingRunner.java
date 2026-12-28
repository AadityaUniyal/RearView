package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Secret;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A runner that only notes what it was told. */
final class RecordingRunner implements FeedRunner {

    final Map<String, FeedSettings> running = new LinkedHashMap<>();
    final Map<String, Optional<Secret>> keys = new LinkedHashMap<>();
    final List<String> calls = new ArrayList<>();

    @Override
    public synchronized void start(FeedSettings settings, Optional<Secret> key) {
        running.put(settings.id(), settings);
        keys.put(settings.id(), key);
        calls.add("start " + settings.id());
    }

    @Override
    public synchronized void stop(String feedId) {
        if (running.remove(feedId) != null) {
            calls.add("stop " + feedId);
        }
    }

    @Override
    public synchronized RunState state(String feedId) {
        return new RunState(running.containsKey(feedId) ? "polling" : "stopped", "");
    }
}
