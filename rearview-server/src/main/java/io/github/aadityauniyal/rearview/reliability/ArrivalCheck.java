package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.core.WaitStats;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.TrueArrival;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Measures the whole reliability pipeline against the simulator's known answers. The simulated feed is polled,
 * ingested, stored and summarized exactly as a live one would be; then each detected arrival is matched to the
 * stop the bus truly reached on that trip, and each hour's average wait is set beside the wait computed from the
 * true arrivals with the same code.
 *
 * <p>Detected times are by the vehicle's clock, as they are in production, so the timing error includes the
 * simulated clock skew. Run with no skew to see the detector's own error.
 */
public final class ArrivalCheck {

    private static final int FEED = 1;

    /** Spread of a set of numbers. */
    public record Spread(int count, double median, double p90, double mean) {

        static Spread of(List<Double> values) {
            if (values.isEmpty()) {
                return new Spread(0, Double.NaN, Double.NaN, Double.NaN);
            }
            double[] sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
            return new Spread(sorted.length, quantile(sorted, 0.5), quantile(sorted, 0.9),
                    Arrays.stream(sorted).average().orElse(Double.NaN));
        }

        private static double quantile(double[] sorted, double q) {
            return sorted[Math.min(sorted.length - 1, (int) Math.floor(q * sorted.length))];
        }
    }

    /**
     * @param trueArrivals        stops the simulated buses reached
     * @param detected            arrivals the pipeline stored
     * @param matched             detected arrivals that are a true arrival of the same trip at the same stop
     * @param missedWithTripId    true arrivals not detected, of buses that did report their trip
     * @param withoutTripId       true arrivals of buses that never reported their trip, which cannot be detected
     * @param timingError         detected minus true arrival time, in seconds
     * @param absoluteTimingError its size, in seconds
     * @param interpolated        matched arrivals that were filled in between pings rather than seen at the stop
     * @param interpolatedError   the size of their timing error, in seconds
     * @param waitError           per route, direction, stop and hour: detected average wait over true, minus 1
     * @param pooledDetected      every hour's headways together, as detected
     * @param pooledTrue          the same from the true arrivals
     */
    public record Report(int trueArrivals, int detected, int matched, int missedWithTripId, int withoutTripId,
            Spread timingError, Spread absoluteTimingError, int interpolated, Spread interpolatedError,
            Spread waitError, WaitStats pooledDetected, WaitStats pooledTrue) {

        public double recall() {
            return (double) matched / trueArrivals;
        }

        /** Recall among buses that reported their trip: what the detector itself achieves. */
        public double recallWithTripId() {
            return (double) matched / (trueArrivals - withoutTripId);
        }

        public double precision() {
            return detected == 0 ? Double.NaN : (double) matched / detected;
        }

        /** Average wait over all hours from detected arrivals, over the same from true arrivals, minus 1. */
        public double pooledWaitError() {
            return pooledDetected.averageWaitSeconds().orElse(Double.NaN)
                    / pooledTrue.averageWaitSeconds().orElse(Double.NaN) - 1;
        }

        public String toText() {
            return String.format(Locale.ROOT, """
                    Arrivals: %d true, %d detected, %d matched
                      recall %.1f%% (%.1f%% of buses that report their trip), precision %.1f%%
                      %d true arrivals by buses without a trip id; %d missed by buses with one
                    Timing, detected minus true: median %+.1f s, mean %+.1f s; |error| median %.1f s, p90 %.1f s
                      %d matched arrivals interpolated between pings: |error| median %.1f s, p90 %.1f s
                    Average wait per stop and hour, detected vs true: |error| median %.1f%%, p90 %.1f%% (%d hours)
                      over all hours: %.0f s detected vs %.0f s true (%+.1f%%)
                    """, trueArrivals, detected, matched, 100 * recall(), 100 * recallWithTripId(),
                    100 * precision(), withoutTripId, missedWithTripId, timingError.median(), timingError.mean(),
                    absoluteTimingError.median(), absoluteTimingError.p90(), interpolated,
                    interpolatedError.median(), interpolatedError.p90(), 100 * waitError.median(),
                    100 * waitError.p90(), waitError.count(),
                    pooledDetected.averageWaitSeconds().orElse(Double.NaN),
                    pooledTrue.averageWaitSeconds().orElse(Double.NaN), 100 * pooledWaitError());
        }
    }

    private ArrivalCheck() {
    }

    /**
     * Simulates a day of {@code city}, which must have a time zone, polling every {@code pollSeconds}, and
     * measures what the pipeline made of it.
     */
    public static Report run(StaticGtfs city, SimulationOptions options, int pollSeconds) throws IOException {
        FeedSimulator simulator = new FeedSimulator(city, options);
        MemoryPingStore pings = new MemoryPingStore();
        MemoryReliabilityStore store = new MemoryReliabilityStore();
        Ingester ingester = new Ingester(pings, FEED);
        long first = simulator.firstDeparture();
        long last = simulator.lastArrival();
        for (long t = first - 60; t <= last + 120; t += pollSeconds) {
            ingester.ingest(Instant.ofEpochSecond(t), simulator.snapshotAt(t));
        }
        HourlySummarizer summarizer = HourlySummarizer.withDefaults(FEED, pings, store, () -> city);
        summarizer.finishDueHours(Instant.ofEpochSecond(last + 3 * 3600), first * 1000);

        List<TrueArrival> truth = simulator.trueArrivals();
        Map<String, TrueArrival> byTripStop = new HashMap<>();
        Map<String, Boolean> reportsTrip = new HashMap<>();
        for (TrueArrival arrival : truth) {
            byTripStop.put(arrival.tripId() + "#" + arrival.sequence(), arrival);
        }
        List<StopArrival> detected = new ArrayList<>();
        for (String routeId : city.routes().keySet()) {
            for (String stopId : stopsOf(city, routeId)) {
                detected.addAll(store.arrivals(FEED, routeId, stopId, 0, Long.MAX_VALUE));
            }
        }
        List<Double> errors = new ArrayList<>();
        List<Double> absolute = new ArrayList<>();
        List<Double> interpolatedAbsolute = new ArrayList<>();
        int matched = 0;
        for (StopArrival arrival : detected) {
            TrueArrival real = byTripStop.get(arrival.tripId() + "#" + arrival.stopSequence());
            reportsTrip.put(arrival.tripId(), true);
            if (real == null || !real.stopId().equals(arrival.stopId())) {
                continue;
            }
            matched++;
            double error = arrival.arrivalMillis() / 1000.0 - real.arrivalSeconds();
            errors.add(error);
            absolute.add(Math.abs(error));
            if (arrival.interpolated()) {
                interpolatedAbsolute.add(Math.abs(error));
            }
        }
        // A bus that never gave its trip has no pings in the route index; the simulator says which those were.
        List<String> silent = simulator.tripsWithoutTripId();
        int withoutTripId = (int) truth.stream().filter(a -> silent.contains(a.tripId())).count();
        int missedWithTripId = truth.size() - withoutTripId - matched;

        List<StopArrival> trueStopArrivals = truth.stream().map(a -> new StopArrival(FEED, a.routeId(),
                city.trips().get(a.tripId()).directionId(), a.stopId(), a.sequence(), a.tripId(), a.vehicleId(),
                a.arrivalSeconds() * 1000)).toList();
        WaitCalculator calculator = new WaitCalculator(city, HourlySummarizer.DEFAULT_MAX_GAP);
        List<Double> waitErrors = new ArrayList<>();
        WaitStats pooledDetected = WaitStats.EMPTY;
        WaitStats pooledTrue = WaitStats.EMPTY;
        for (String routeId : city.routes().keySet()) {
            for (String stopId : stopsOf(city, routeId)) {
                for (HourlySummary summary : store.summaries(FEED, routeId, stopId, 0, Long.MAX_VALUE)) {
                    WaitStats real = calculator.figures(FEED, routeId, summary.directionId(), stopId,
                            summary.hourStartMillis(), summary.hourStartMillis() + HourlySummary.HOUR_MILLIS,
                            trueStopArrivals).actual();
                    pooledDetected = pooledDetected.plus(summary.actual());
                    pooledTrue = pooledTrue.plus(real);
                    if (summary.actual().averageWaitSeconds().isPresent() && real.averageWaitSeconds().isPresent()) {
                        waitErrors.add(Math.abs(summary.actual().averageWaitSeconds().getAsDouble()
                                / real.averageWaitSeconds().getAsDouble() - 1));
                    }
                }
            }
        }
        return new Report(truth.size(), detected.size(), matched, missedWithTripId, withoutTripId,
                Spread.of(errors), Spread.of(absolute), interpolatedAbsolute.size(), Spread.of(interpolatedAbsolute),
                Spread.of(waitErrors), pooledDetected, pooledTrue);
    }

    private static List<String> stopsOf(StaticGtfs city, String routeId) {
        return city.trips().values().stream().filter(t -> t.routeId().equals(routeId)).map(Trip::id)
                .flatMap(id -> city.stopTimes(id).stream()).map(StopTime::stopId).distinct().sorted().toList();
    }
}
