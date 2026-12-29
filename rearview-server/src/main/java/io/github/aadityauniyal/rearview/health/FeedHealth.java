package io.github.aadityauniyal.rearview.health;

import java.util.List;
import java.util.Map;

/**
 * How usable a feed is, measured over the snapshots seen. Shares are between 0 and 1; times are seconds, and -1
 * where there was nothing to measure.
 *
 * @param snapshots              snapshots read
 * @param unparseable            snapshots that were not GTFS-Realtime
 * @param differential           snapshots that sent only changes
 * @param vehiclesMin            fewest distinct vehicles in one snapshot
 * @param vehiclesMedian         median distinct vehicles per snapshot
 * @param vehiclesMax            most distinct vehicles in one snapshot
 * @param distinctVehicles       distinct vehicles over the whole period
 * @param pings                  usable vehicle positions over all snapshots
 * @param droppedEntities        vehicle entities dropped for no position, a bad position or no vehicle id
 * @param badPositionShare       share of vehicle entities with an impossible position or 0, 0
 * @param duplicateShare         share of pings repeating a vehicle already listed in the same snapshot
 * @param tripShare              share of pings that name a trip
 * @param noTimestampShare       share of pings without a vehicle timestamp
 * @param reports                distinct reports: a vehicle and its own timestamp, counted once however many
 *                               snapshots repeat it
 * @param reportIntervalMedian   median seconds between a vehicle's consecutive reports
 * @param reportIntervalP90      90th percentile of the same
 * @param reportAgeMedian        median seconds from a report's timestamp to the fetch that first saw it
 * @param reportAgeP90           90th percentile of the same
 * @param futureReportShare      share of reports stamped more than 30 seconds after the fetch that saw them,
 *                               a sign of vehicle clocks running fast
 * @param liveTrips              distinct trip ids seen
 * @param liveTripsInStaticGtfs  how many of them the static GTFS has, or -1 if no static GTFS was given
 * @param staticGtfsProblems     rows the static GTFS reader skipped, by kind
 * @param warnings               plain-language notes for the admin
 */
public record FeedHealth(
        long snapshots,
        long unparseable,
        long differential,
        int vehiclesMin,
        int vehiclesMedian,
        int vehiclesMax,
        long distinctVehicles,
        long pings,
        long droppedEntities,
        double badPositionShare,
        double duplicateShare,
        double tripShare,
        double noTimestampShare,
        long reports,
        long reportIntervalMedian,
        long reportIntervalP90,
        long reportAgeMedian,
        long reportAgeP90,
        double futureReportShare,
        long liveTrips,
        long liveTripsInStaticGtfs,
        Map<String, Integer> staticGtfsProblems,
        List<String> warnings) {

    public FeedHealth {
        staticGtfsProblems = Map.copyOf(staticGtfsProblems);
        warnings = List.copyOf(warnings);
    }

    /** The report as text, for the console; the admin pages show the same figures from the API. */
    public String toText() {
        StringBuilder out = new StringBuilder();
        line(out, "snapshots", snapshots + (unparseable > 0 ? " (" + unparseable + " not GTFS-Realtime)" : "")
                + (differential > 0 ? " (" + differential + " differential)" : ""));
        line(out, "vehicles per snapshot", vehiclesMin + " min, " + vehiclesMedian + " median, " + vehiclesMax
                + " max; " + distinctVehicles + " distinct");
        line(out, "pings", pings + ", " + droppedEntities + " vehicle entities dropped");
        line(out, "bad positions", percent(badPositionShare));
        line(out, "listed twice in a snapshot", percent(duplicateShare));
        line(out, "pings with a trip id", percent(tripShare));
        line(out, "pings without a timestamp", percent(noTimestampShare));
        line(out, "distinct reports", String.valueOf(reports));
        line(out, "seconds between reports", seconds(reportIntervalMedian) + " median, "
                + seconds(reportIntervalP90) + " p90");
        line(out, "report age when first seen", seconds(reportAgeMedian) + " median, " + seconds(reportAgeP90)
                + " p90");
        line(out, "reports from the future", percent(futureReportShare));
        line(out, "live trip ids", liveTrips + (liveTripsInStaticGtfs < 0 ? " (no static GTFS given)"
                : ", " + liveTripsInStaticGtfs + " found in the static GTFS ("
                        + percent(liveTrips == 0 ? 0 : (double) liveTripsInStaticGtfs / liveTrips) + ")"));
        if (!staticGtfsProblems.isEmpty()) {
            staticGtfsProblems.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(e -> line(out, "static GTFS: " + e.getKey(), String.valueOf(e.getValue())));
        }
        for (String warning : warnings) {
            out.append("warning: ").append(warning).append('\n');
        }
        return out.toString();
    }

    private static void line(StringBuilder out, String label, String value) {
        out.append(String.format("%-30s %s%n", label, value));
    }

    private static String percent(double share) {
        return String.format("%.1f%%", share * 100);
    }

    private static String seconds(long value) {
        return value < 0 ? "n/a" : value + " s";
    }
}
