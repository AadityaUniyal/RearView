package io.github.aadityauniyal.rearview.record;

import java.time.Instant;

/** One raw snapshot as fetched, with when it was fetched. */
public record RecordedSnapshot(Instant fetchedAt, byte[] bytes) {
}
