package io.github.aadityauniyal.rearview.poll;

import java.io.IOException;

/** Where a feed's bytes come from: a publisher over HTTP, or the simulator. */
public interface FeedSource {

    /** Fetches the current snapshot. */
    byte[] fetch() throws IOException;
}
