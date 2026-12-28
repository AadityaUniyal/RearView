package io.github.aadityauniyal.rearview.health;

import io.github.aadityauniyal.rearview.feed.FeedFormatException;
import io.github.aadityauniyal.rearview.feed.FeedParser;
import io.github.aadityauniyal.rearview.feed.FeedSnapshot;
import io.github.aadityauniyal.rearview.feed.VehiclePing;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Measures a feed's health from its snapshots, fed in fetch order. It keeps one entry per vehicle and per trip id
 * plus fixed-size histograms, so it can run over days of recordings.
 *
 * <p>A vehicle's consecutive reports more than {@link #SERVICE_BREAK_SECONDS} apart are treated as a break in
 * service, not a slow report, so a bus parked overnight does not distort the interval.
 */
public final class FeedHealthMeter {

    static final int SERVICE_BREAK_SECONDS = 600;
    static final int FUTURE_TOLERANCE_SECONDS = 30;

    private long snapshots;
    private long unparseable;
    private long differential;
    private final SecondsHistogram vehiclesPerSnapshot = new SecondsHistogram(100_000);
    private int vehiclesMin = Integer.MAX_VALUE;
    private int vehiclesMax;
    private long vehicleEntities;
    private long pings;
    private long dropped;
    private long badPositions;
    private long duplicates;
    private long withTrip;
    private long withoutTimestamp;
    private long reports;
    private long futureReports;
    private final Map<String, Long> lastReport = new HashMap<>();
    private final Set<String> tripIds = new HashSet<>();
    private final Set<String> vehicles = new HashSet<>();
    private final SecondsHistogram intervals = new SecondsHistogram(SERVICE_BREAK_SECONDS);
    private final SecondsHistogram ages = new SecondsHistogram(3600);

    /** Adds one fetched snapshot. Bytes that do not parse are counted, not thrown. */
    public void add(Instant fetchedAt, byte[] bytes) {
        snapshots++;
        FeedSnapshot snapshot;
        try {
            snapshot = FeedParser.parse(bytes);
        } catch (FeedFormatException e) {
            unparseable++;
            return;
        }
        if (snapshot.differential()) {
            differential++;
        }
        int droppedHere = snapshot.withoutPosition() + snapshot.badPosition() + snapshot.withoutVehicleId();
        dropped += droppedHere;
        badPositions += snapshot.badPosition();
        vehicleEntities += snapshot.pings().size() + droppedHere;
        Set<String> seen = new HashSet<>();
        long fetchedSecond = fetchedAt.getEpochSecond();
        for (VehiclePing ping : snapshot.pings()) {
            pings++;
            if (!seen.add(ping.vehicleId())) {
                duplicates++;
                continue;
            }
            vehicles.add(ping.vehicleId());
            if (ping.hasTrip()) {
                withTrip++;
                tripIds.add(ping.tripId());
            }
            if (!ping.hasTimestamp()) {
                withoutTimestamp++;
                continue;
            }
            Long previous = lastReport.get(ping.vehicleId());
            if (previous != null && ping.timestampSeconds() <= previous) {
                continue;
            }
            reports++;
            lastReport.put(ping.vehicleId(), ping.timestampSeconds());
            if (previous != null) {
                long gap = ping.timestampSeconds() - previous;
                if (gap <= SERVICE_BREAK_SECONDS) {
                    intervals.add(gap);
                }
            }
            long age = fetchedSecond - ping.timestampSeconds();
            if (age < -FUTURE_TOLERANCE_SECONDS) {
                futureReports++;
            }
            ages.add(Math.max(0, age));
        }
        vehiclesPerSnapshot.add(seen.size());
        vehiclesMin = Math.min(vehiclesMin, seen.size());
        vehiclesMax = Math.max(vehiclesMax, seen.size());
    }

    /** The health measured so far, matching live trip ids against the static GTFS if one is given. */
    public FeedHealth result(Optional<StaticGtfs> gtfs) {
        long listed = pings - duplicates;
        long matched = gtfs.map(g -> tripIds.stream().filter(g.trips()::containsKey).count()).orElse(-1L);
        List<String> warnings = new ArrayList<>();
        double tripShare = share(withTrip, listed);
        if (snapshots > 0 && unparseable == snapshots) {
            warnings.add("no snapshot was GTFS-Realtime: check the URL and the key");
        }
        if (differential > 0) {
            warnings.add("the feed sends differential updates; RearView expects whole snapshots");
        }
        if (listed > 0 && tripShare < 0.5) {
            warnings.add("fewer than half of pings name a trip, so most buses cannot be tied to a route");
        }
        if (listed > 0 && share(withoutTimestamp, listed) > 0.1) {
            warnings.add("more than 10% of pings have no timestamp and are left out of the timing figures");
        }
        if (matched >= 0 && !tripIds.isEmpty() && matched < 0.8 * tripIds.size()) {
            warnings.add("under 80% of live trip ids are in the static GTFS: it may be out of date");
        }
        if (reports > 0 && share(futureReports, reports) > 0.01) {
            warnings.add("over 1% of reports are stamped in the future: some vehicle clocks run fast");
        }
        return new FeedHealth(
                snapshots,
                unparseable,
                differential,
                vehiclesMin == Integer.MAX_VALUE ? 0 : vehiclesMin,
                (int) Math.max(0, vehiclesPerSnapshot.percentile(0.5)),
                vehiclesMax,
                vehicles.size(),
                pings,
                dropped,
                share(badPositions, vehicleEntities),
                share(duplicates, listed),
                tripShare,
                share(withoutTimestamp, listed),
                reports,
                intervals.percentile(0.5),
                intervals.percentile(0.9),
                ages.percentile(0.5),
                ages.percentile(0.9),
                share(futureReports, reports),
                tripIds.size(),
                matched,
                gtfs.map(StaticGtfs::problems).orElse(Map.of()),
                warnings);
    }

    private static double share(long part, long whole) {
        return whole == 0 ? 0 : (double) part / whole;
    }
}
