package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.feed.Feed;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A listener that keeps everything it hears, for tests. */
class Recording implements SnapshotListener {

    final List<Instant> snapshots = new CopyOnWriteArrayList<>();
    final List<Exception> failures = new CopyOnWriteArrayList<>();
    final List<String> feeds = new CopyOnWriteArrayList<>();

    @Override
    public void onSnapshot(Feed feed, Instant fetchedAt, byte[] bytes) {
        snapshots.add(fetchedAt);
        feeds.add(feed.id());
    }

    @Override
    public void onFailure(Feed feed, Instant failedAt, Exception error) {
        failures.add(error);
        feeds.add(feed.id());
    }
}
