package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Secret;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Feed keys kept only in memory, so they are gone when the server stops. */
public final class MemoryFeedKeys implements FeedKeys {

    private final ConcurrentHashMap<String, Secret> byFeed = new ConcurrentHashMap<>();

    @Override
    public Optional<Secret> get(String feedId) {
        return Optional.ofNullable(byFeed.get(feedId));
    }

    @Override
    public void put(String feedId, Secret key) {
        byFeed.put(feedId, key);
    }

    @Override
    public void remove(String feedId) {
        byFeed.remove(feedId);
    }
}
