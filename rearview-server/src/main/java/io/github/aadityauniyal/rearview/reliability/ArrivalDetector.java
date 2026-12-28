package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.sim.Geo;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds when a bus reached each stop of its trip, from its pings.
 *
 * <p>A bus on a trip arrives at a stop the first time a ping puts it within the radius of that stop. Stops are
 * matched in trip order: once stop k is matched, only stops after k can match, so a loop that ends near where it
 * began is read correctly and a stop is counted once per trip. A stop with no ping inside its radius, because the
 * bus passed between two pings or the pings were lost, gets no arrival rather than a guessed one.
 *
 * <p>Routes that come back along the same road put later stops close to earlier ones. So a stop further along
 * the trip is only accepted if the bus could have got there: its scheduled running time from the last matched
 * stop may be at most {@link #SPEED_MARGIN} times the time that has passed, plus {@link #SLACK_SECONDS}. A bus
 * twice as fast as its timetable is already rare.
 *
 * <p>The arrival time is the first ping inside the radius, so it is late by however long the bus was inside the
 * radius before that ping: up to one ping interval. Interpolating between pings would remove most of that bias;
 * it is left for a measured improvement.
 */
public final class ArrivalDetector {

    /** The default radius around a stop, in metres. */
    public static final double DEFAULT_RADIUS_METRES = 50;

    /** How much faster than its schedule a bus is believed to run between stops. */
    public static final double SPEED_MARGIN = 2.0;

    /** Allowance on top of that, for timetables rounded to the minute. */
    public static final long SLACK_SECONDS = 120;

    /** A vehicle unseen for this long starts its trip afresh, as a trip id can repeat the next day. */
    public static final long RESET_AFTER_MILLIS = 2 * 3600_000L;

    private final StaticGtfs gtfs;
    private final double radiusMetres;

    public ArrivalDetector(StaticGtfs gtfs, double radiusMetres) {
        if (!(radiusMetres > 0)) {
            throw new IllegalArgumentException("radius must be positive");
        }
        this.gtfs = gtfs;
        this.radiusMetres = radiusMetres;
    }

    /**
     * Arrivals in one vehicle's pings, which must be that vehicle's only and oldest first. Pings without a trip,
     * or on a trip the static GTFS does not have, are passed over.
     */
    public List<StopArrival> detect(int feed, List<Ping> track) {
        List<StopArrival> out = new ArrayList<>();
        String tripId = null;
        List<StopTime> stops = List.of();
        int matched = -1;
        long matchedAt = 0;
        long lastSeen = Long.MIN_VALUE;
        for (Ping ping : track) {
            if (ping.tripId().isEmpty()) {
                continue;
            }
            boolean resume = lastSeen != Long.MIN_VALUE
                    && ping.timestampMillis() - lastSeen < RESET_AFTER_MILLIS;
            lastSeen = ping.timestampMillis();
            if (!ping.tripId().equals(tripId) || !resume) {
                tripId = ping.tripId();
                stops = gtfs.stopTimes(tripId);
                matched = -1;
            }
            Trip trip = gtfs.trips().get(tripId);
            if (trip == null || stops.isEmpty()) {
                continue;
            }
            int found = nextStopWithin(stops, matched, matchedAt, ping);
            if (found < 0) {
                continue;
            }
            StopTime stop = stops.get(found);
            out.add(new StopArrival(feed, trip.routeId(), trip.directionId() == 0 || trip.directionId() == 1
                    ? trip.directionId() : Ping.NONE, stop.stopId(), stop.sequence(), tripId, ping.vehicleId(),
                    ping.timestampMillis()));
            matched = found;
            matchedAt = ping.timestampMillis();
        }
        return out;
    }

    /** The first stop after {@code matched} that the ping is within the radius of and the bus could reach. */
    private int nextStopWithin(List<StopTime> stops, int matched, long matchedAt, Ping ping) {
        double elapsedSeconds = (ping.timestampMillis() - matchedAt) / 1000.0;
        for (int i = matched + 1; i < stops.size(); i++) {
            StopTime candidate = stops.get(i);
            if (matched >= 0 && !reachable(stops.get(matched), candidate, elapsedSeconds)) {
                // Later stops are further still, so none of them is reachable either.
                return -1;
            }
            Stop stop = gtfs.stops().get(candidate.stopId());
            if (stop != null && Geo.metres(ping.latitude(), ping.longitude(), stop.latitude(),
                    stop.longitude()) <= radiusMetres) {
                return i;
            }
        }
        return -1;
    }

    private static boolean reachable(StopTime from, StopTime to, double elapsedSeconds) {
        if (from.departureSeconds() == StopTime.NO_TIME || to.arrivalSeconds() == StopTime.NO_TIME) {
            return true;
        }
        long scheduled = to.arrivalSeconds() - from.departureSeconds();
        return scheduled <= SPEED_MARGIN * elapsedSeconds + SLACK_SECONDS;
    }
}
