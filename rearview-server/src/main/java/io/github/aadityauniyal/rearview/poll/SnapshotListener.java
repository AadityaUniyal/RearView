package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.feed.Feed;
import java.time.Instant;

/** Receives what pollers fetch. Called from polling threads, so implementations must be thread-safe. */
public interface SnapshotListener {

    void onSnapshot(Feed feed, Instant fetchedAt, byte[] bytes);

    void onFailure(Feed feed, Instant failedAt, Exception error);
}
