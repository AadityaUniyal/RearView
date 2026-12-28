package io.github.aadityauniyal.rearview.ingest;

/**
 * What one snapshot's ingest did with its pings.
 *
 * @param written        pings stored
 * @param unchanged      pings whose vehicle had already reported this time or a later one
 * @param duplicates     extra listings of a vehicle already in the snapshot
 * @param withoutTime    pings with neither their own time nor a header time
 * @param fromTheFuture  pings stamped more than {@link Ingester#MAX_AHEAD} after the fetch, left out
 */
public record IngestResult(int written, int unchanged, int duplicates, int withoutTime, int fromTheFuture) {
}
