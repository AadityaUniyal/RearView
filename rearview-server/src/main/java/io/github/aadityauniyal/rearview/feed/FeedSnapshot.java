package io.github.aadityauniyal.rearview.feed;

import java.util.List;

/**
 * The vehicle positions in one fetch of a live feed, with counts of what was left out and why.
 *
 * @param headerTimestampSeconds when the publisher produced the snapshot, in POSIX seconds, or {@code 0}
 * @param differential           whether the feed sent only changes; RearView expects whole snapshots
 * @param entities               entities in the message, of any kind
 * @param pings                  the usable vehicle positions
 * @param withoutPosition        vehicle entities with no position
 * @param badPosition            positions outside the valid range, or at exactly 0, 0
 * @param withoutVehicleId       vehicle entities with neither a vehicle id nor a label
 */
public record FeedSnapshot(
        long headerTimestampSeconds,
        boolean differential,
        int entities,
        List<VehiclePing> pings,
        int withoutPosition,
        int badPosition,
        int withoutVehicleId) {

    public FeedSnapshot {
        pings = List.copyOf(pings);
    }
}
