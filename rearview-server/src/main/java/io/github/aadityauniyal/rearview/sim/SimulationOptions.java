package io.github.aadityauniyal.rearview.sim;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * How the simulated feed behaves: when its service day starts, how often vehicles report, and how often each kind
 * of fault happens. Rates are probabilities between 0 and 1.
 *
 * @param seed                 makes every run reproducible
 * @param serviceDayStart      POSIX seconds of the service day's midnight, which GTFS times count from
 * @param pingIntervalSeconds  how often a vehicle reports
 * @param pingJitterSeconds    how far each report may be early or late
 * @param gapRate              chance a report is lost
 * @param duplicateRate        chance a vehicle appears twice in one snapshot
 * @param missingTripRate      chance a vehicle never reports its trip
 * @param noFixRate            chance a report has no GPS fix and says 0, 0
 * @param clockSkewSeconds     spread of each vehicle's clock error, as one standard deviation
 * @param delaySeconds         spread of a trip's delay at its first stop, as one standard deviation
 * @param runningTimeSpread    spread of each segment's running time around the schedule, as a fraction
 */
public record SimulationOptions(
        long seed,
        long serviceDayStart,
        int pingIntervalSeconds,
        int pingJitterSeconds,
        double gapRate,
        double duplicateRate,
        double missingTripRate,
        double noFixRate,
        double clockSkewSeconds,
        double delaySeconds,
        double runningTimeSpread) {

    public SimulationOptions {
        if (pingIntervalSeconds < 1 || pingJitterSeconds < 0 || pingJitterSeconds * 2 >= pingIntervalSeconds) {
            throw new IllegalArgumentException("ping jitter must be less than half the ping interval");
        }
        for (double rate : new double[] {gapRate, duplicateRate, missingTripRate, noFixRate}) {
            if (!(rate >= 0 && rate < 1)) {
                throw new IllegalArgumentException("rates must be at least 0 and below 1");
            }
        }
        if (clockSkewSeconds < 0 || delaySeconds < 0 || runningTimeSpread < 0 || runningTimeSpread > 0.5) {
            throw new IllegalArgumentException("spreads must be at least 0, and the running time spread at most 0.5");
        }
    }

    /** Midnight of a service date in a zone, as GTFS counts it, in POSIX seconds. */
    public static long serviceDay(LocalDate date, ZoneId zone) {
        // GTFS counts from "noon minus 12 hours", which differs from midnight only on daylight saving days.
        return date.atTime(LocalTime.NOON).atZone(zone).toEpochSecond() - 12 * 3600;
    }

    /** A feed with no faults: every report arrives, on time, complete. */
    public static SimulationOptions clean(long seed, long serviceDayStart) {
        return new SimulationOptions(seed, serviceDayStart, 10, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /** A feed with the faults live feeds show, at rates chosen for testing rather than measured anywhere. */
    public static SimulationOptions messy(long seed, long serviceDayStart) {
        return new SimulationOptions(seed, serviceDayStart, 10, 3, 0.1, 0.02, 0.15, 0.01, 20, 120, 0.15);
    }
}
