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
 * began is read correctly and a stop is counted once per trip.
 *
 * <p>Routes that come back along the same road put later stops close to earlier ones. So a stop further along
 * the trip is only accepted if the bus could have got there: its scheduled running time from the last matched
 * stop may be at most {@link #SPEED_MARGIN} times the time that has passed, plus {@link #SLACK_SECONDS}. A bus
 * twice as fast as its timetable is already rare.
 *
 * <p>A bus that passes a stop between two pings has no ping inside its radius. When stops on either side of it
 * are matched, the stop is filled in: the pings in between are placed along the straight lines from stop to stop,
 * and the time is interpolated between the last ping before the stop and the first one after it. Pings more than
 * {@link #MAX_OFF_ROUTE_METRES} from those lines are not used, and neither is a pair of pings more than
 * {@link #MAX_FILL_GAP_MILLIS} apart, as the bus may have stopped anywhere in that time. Such arrivals are marked
 * {@link StopArrival#interpolated()}. Stops before the first match of a trip are not filled, as nothing shows the
 * bus was ever on the route there.
 *
 * <p>The arrival time of a matched stop is the first ping inside the radius, so it is late by however long the
 * bus was inside the radius before that ping: up to one ping interval.
 */
public final class ArrivalDetector {

    /** The default radius around a stop, in metres. */
    public static final double DEFAULT_RADIUS_METRES = 50;

    /** How much faster than its schedule a bus is believed to run between stops. */
    public static final double SPEED_MARGIN = 2.0;

    /** Allowance on top of that, for timetables rounded to the minute. */
    public static final long SLACK_SECONDS = 120;

    /** A ping further than this from the line between stops is not used to fill a stop in. */
    public static final double MAX_OFF_ROUTE_METRES = 150;

    /** Two pings further apart than this are not used to fill in a stop between them. */
    public static final long MAX_FILL_GAP_MILLIS = 300_000;

    /** A vehicle unseen for this long starts its trip afresh, as a trip id can repeat the next day. */
    public static final long RESET_AFTER_MILLIS = 2 * 3600_000L;

    private static final double METRES_PER_DEGREE = Geo.metres(0, 0, 1, 0);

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
        // The pings on this trip since the last matched stop, starting with the one that matched it.
        List<Ping> since = new ArrayList<>();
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
                since.clear();
            }
            Trip trip = gtfs.trips().get(tripId);
            if (trip == null || stops.isEmpty()) {
                continue;
            }
            int found = nextStopWithin(stops, matched, matchedAt, ping);
            if (found < 0) {
                if (matched >= 0) {
                    since.add(ping);
                }
                continue;
            }
            if (matched >= 0 && found > matched + 1) {
                since.add(ping);
                fill(feed, trip, stops, matched, found, since, out);
            }
            StopTime stop = stops.get(found);
            out.add(new StopArrival(feed, trip.routeId(), trip.directionId(), stop.stopId(), stop.sequence(), tripId,
                    ping.vehicleId(), ping.timestampMillis()));
            matched = found;
            matchedAt = ping.timestampMillis();
            since.clear();
            since.add(ping);
        }
        return out;
    }

    /**
     * Fills in the stops strictly between {@code from} and {@code to}, which are matched, from the pings in between.
     * Each ping is placed at its distance along the stop-to-stop lines; a stop takes its time from the first pair
     * of consecutive usable pings that lie either side of it.
     */
    private void fill(int feed, Trip trip, List<StopTime> stops, int from, int to, List<Ping> pings,
            List<StopArrival> out) {
        int n = to - from + 1;
        double[] x = new double[n];
        double[] y = new double[n];
        double[] along = new double[n];
        Stop origin = gtfs.stops().get(stops.get(from).stopId());
        for (int i = 0; i < n; i++) {
            Stop stop = gtfs.stops().get(stops.get(from + i).stopId());
            if (origin == null || stop == null) {
                return;
            }
            x[i] = east(origin, stop.latitude(), stop.longitude());
            y[i] = north(origin, stop.latitude());
            if (i > 0) {
                along[i] = along[i - 1] + Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
            }
        }
        List<long[]> placed = new ArrayList<>(); // {time ms, distance along in mm}
        for (Ping ping : pings) {
            double px = east(origin, ping.latitude(), ping.longitude());
            double py = north(origin, ping.latitude());
            double best = Double.POSITIVE_INFINITY;
            double bestAlong = 0;
            for (int i = 1; i < n; i++) {
                double dx = x[i] - x[i - 1];
                double dy = y[i] - y[i - 1];
                double length2 = dx * dx + dy * dy;
                double t = length2 == 0 ? 0
                        : Math.max(0, Math.min(1, ((px - x[i - 1]) * dx + (py - y[i - 1]) * dy) / length2));
                double off = Math.hypot(px - (x[i - 1] + t * dx), py - (y[i - 1] + t * dy));
                if (off < best) {
                    best = off;
                    bestAlong = along[i - 1] + t * Math.sqrt(length2);
                }
            }
            if (best <= MAX_OFF_ROUTE_METRES) {
                placed.add(new long[] {ping.timestampMillis(), Math.round(bestAlong * 1000)});
            }
        }
        int pair = 0;
        for (int k = 1; k < n - 1; k++) {
            long target = Math.round(along[k] * 1000);
            while (pair + 1 < placed.size() && placed.get(pair + 1)[1] < target) {
                pair++;
            }
            if (pair + 1 >= placed.size()) {
                return;
            }
            long[] a = placed.get(pair);
            long[] b = placed.get(pair + 1);
            if (a[1] > target || b[0] - a[0] > MAX_FILL_GAP_MILLIS) {
                continue;
            }
            long at = b[1] == a[1] ? a[0]
                    : a[0] + Math.round((double) (target - a[1]) / (b[1] - a[1]) * (b[0] - a[0]));
            StopTime stop = stops.get(from + k);
            out.add(new StopArrival(feed, trip.routeId(), trip.directionId(), stop.stopId(), stop.sequence(),
                    trip.id(), pings.get(0).vehicleId(), at, true));
        }
    }

    // Local flat coordinates in metres around the first stop: within a few kilometres the error is far below GPS's.
    private static double east(Stop origin, double latitude, double longitude) {
        return (longitude - origin.longitude()) * METRES_PER_DEGREE * Math.cos(Math.toRadians(origin.latitude()));
    }

    private static double north(Stop origin, double latitude) {
        return (latitude - origin.latitude()) * METRES_PER_DEGREE;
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
