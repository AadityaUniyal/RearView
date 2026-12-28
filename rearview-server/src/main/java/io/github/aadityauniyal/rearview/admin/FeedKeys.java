package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Secret;
import java.io.IOException;
import java.util.Optional;

/** Where feed keys are kept, apart from the rest of each feed, so nothing that shows a feed can show its key. */
public interface FeedKeys {

    Optional<Secret> get(String feedId) throws IOException;

    void put(String feedId, Secret key) throws IOException;

    void remove(String feedId) throws IOException;
}
