package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.HourlySummary;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Turns one feed's stored pings into finished hours: the arrivals in each hour and, for every route, direction and
 * stop that had a bus or a scheduled one, the hour's wait figures.
 *
 * <p>Hours are the feed's local hours, from its static GTFS time zone, so "8 to 9" in Delhi is 08:00 to 09:00 IST
 * and not the UTC hour, which would run from 08:30. A feed without a time zone uses UTC hours.
 *
 * <p>An hour is finished {@link #lateness} after it ends: the watermark. Pings that arrive later than that are
 * still stored, and the hour can be summarized again. Hours are finished in order, because a headway that closes
 * in one hour may open in the hour before, whose arrivals are read back from the store.
 *
 * <p>Late pings mark their hour (see {@link LateHourMarker}). {@link #recomputeLateHours} summarizes each marked
 * hour again, and the hours after it that read from it: their first headways open in it, and their detection
 * looks back into it.
 *
 * <p>Detection in an hour starts {@link #lookback} before it, so a bus already on its trip at the start of the
 * hour is followed from where it was; arrivals in that earlier stretch belong to the earlier hour and are dropped.
 *
 * <p>Pings that give no trip, whether or not they name a route, are put together by vehicle and placed on
 * scheduled trips by a {@link TripMatcher} before detection, so buses that never report their trip still count.
 */
public final class HourlySummarizer {

    public static final Duration DEFAULT_LATENESS = Duration.ofMinutes(15);
    public static final Duration DEFAULT_MAX_GAP = Duration.ofHours(2);
    public static final Duration DEFAULT_LOOKBACK = Duration.ofHours(1);

    private static final long HOUR = HourlySummary.HOUR_MILLIS;

    /** What summarizing one hour wrote. */
    public record Result(long hourStartMillis, int arrivals, int summaries) {
    }

    private final int feed;
    private final PingStore pings;
    private final ReliabilityStore store;
    private final Supplier<StaticGtfs> gtfs;
    private final double radiusMetres;
    private final Duration lateness;
    private final Duration maxGap;
    private final Duration lookback;

    private StaticGtfs cachedFor;
    private ArrivalDetector detector;
    private TripMatcher matcher;
    private WaitCalculator calculator;
    private long offsetMillis;
    private long skipFrom;
    private long skipTo;

    public HourlySummarizer(int feed, PingStore pings, ReliabilityStore store, Supplier<StaticGtfs> gtfs,
            double radiusMetres, Duration lateness, Duration maxGap, Duration lookback) {
        this.feed = feed;
        this.pings = pings;
        this.store = store;
        this.gtfs = gtfs;
        this.radiusMetres = radiusMetres;
        this.lateness = lateness;
        this.maxGap = maxGap;
        this.lookback = lookback;
    }

    /** A summarizer with the default radius, lateness, longest gap and lookback. */
    public static HourlySummarizer withDefaults(int feed, PingStore pings, ReliabilityStore store,
            Supplier<StaticGtfs> gtfs) {
        return new HourlySummarizer(feed, pings, store, gtfs, ArrivalDetector.DEFAULT_RADIUS_METRES,
                DEFAULT_LATENESS, DEFAULT_MAX_GAP, DEFAULT_LOOKBACK);
    }

    /** The start of this feed's hour that a time falls in. */
    public synchronized long hourOf(long millis) {
        refresh();
        return HourlySummary.hourOf(millis, offsetMillis);
    }

    /** The longest gap counted as a headway. */
    public Duration maxGap() {
        return maxGap;
    }

    /**
     * Makes the hours in {@code [fromHour, toHour)} finish with no arrivals and no figures, now and when
     * recomputed: hours a gap in polling left without data, and those whose first headways would reach back
     * across the gap and read it as a long wait.
     */
    public synchronized void skip(long fromHour, long toHour) {
        skipFrom = fromHour;
        skipTo = toHour;
    }

    /** How long after its end an hour is finished. */
    public Duration lateness() {
        return lateness;
    }

    /**
     * Finishes every hour that is due at {@code now}, in order, starting after the watermark, or at
     * {@code firstHour} for a feed that has none yet. Returns what each hour wrote.
     */
    public synchronized List<Result> finishDueHours(Instant now, long firstHour) throws IOException {
        refresh();
        long next = store.watermark(feed).orElse(HourlySummary.hourOf(firstHour, offsetMillis));
        List<Result> done = new ArrayList<>();
        while (next + HOUR + lateness.toMillis() <= now.toEpochMilli()) {
            done.add(summarize(next));
            next += HOUR;
        }
        return done;
    }

    /** Recomputes late hours, then finishes the hours now due: what a feed's reliability job runs each time. */
    public synchronized List<Result> run(Instant now, long firstHour) throws IOException {
        List<Result> done = new ArrayList<>(recomputeLateHours());
        done.addAll(finishDueHours(now, firstHour));
        return done;
    }

    /**
     * Summarizes again every hour marked late, and the finished hours after it that depend on it, in order. A
     * mark is removed with its hour's new summary, unless it was set again meanwhile.
     */
    public synchronized List<Result> recomputeLateHours() throws IOException {
        refresh();
        OptionalLong watermark = store.watermark(feed);
        SortedMap<Long, Long> late = store.lateHours(feed);
        if (watermark.isEmpty() || late.isEmpty()) {
            return List.of();
        }
        long dependents = (maxGap.toMillis() + lookback.toMillis() + HOUR - 1) / HOUR;
        SortedSet<Long> hours = new TreeSet<>();
        for (long hour : late.keySet()) {
            for (long h = hour; h <= hour + dependents * HOUR && h < watermark.getAsLong(); h += HOUR) {
                hours.add(h);
            }
        }
        List<Result> done = new ArrayList<>();
        for (long hour : hours) {
            Long mark = late.get(hour);
            done.add(summarize(hour, mark == null ? OptionalLong.empty() : OptionalLong.of(mark)));
        }
        return done;
    }

    /** Summarizes one hour from the pings stored now, replacing whatever the hour held. */
    public synchronized Result summarize(long hourStartMillis) throws IOException {
        return summarize(hourStartMillis, OptionalLong.empty());
    }

    private Result summarize(long hourStartMillis, OptionalLong lateMark) throws IOException {
        refresh();
        if (HourlySummary.hourOf(hourStartMillis, offsetMillis) != hourStartMillis) {
            throw new IllegalArgumentException("not the start of one of this feed's hours: " + hourStartMillis);
        }
        if (hourStartMillis >= skipFrom && hourStartMillis < skipTo) {
            store.finishHour(feed, hourStartMillis, List.of(), List.of(), lateMark);
            return new Result(hourStartMillis, 0, 0);
        }
        long end = hourStartMillis + HOUR;
        StaticGtfs city = cachedFor;
        long from = Math.max(0, hourStartMillis - lookback.toMillis());
        List<StopArrival> arrivals = new ArrayList<>();
        // Pings that give no trip, from every route and from none, by vehicle: the trip matcher places them.
        Map<String, List<Ping>> tripless = new LinkedHashMap<>();
        for (Ping ping : pings.routePings(feed, "", from, end, Integer.MAX_VALUE)) {
            tripless.computeIfAbsent(ping.vehicleId(), k -> new ArrayList<>()).add(ping);
        }
        for (String routeId : city.routes().keySet()) {
            Map<String, List<Ping>> tracks = new LinkedHashMap<>();
            for (Ping ping : pings.routePings(feed, routeId, from, end, Integer.MAX_VALUE)) {
                tracks.computeIfAbsent(ping.vehicleId(), k -> new ArrayList<>()).add(ping);
                if (ping.tripId().isEmpty()) {
                    tripless.computeIfAbsent(ping.vehicleId(), k -> new ArrayList<>()).add(ping);
                }
            }
            for (List<Ping> track : tracks.values()) {
                keepInHour(detector.detect(feed, track), hourStartMillis, end, arrivals);
            }
        }
        for (List<Ping> track : tripless.values()) {
            track.sort(Comparator.comparingLong(Ping::timestampMillis));
            keepInHour(detector.detect(feed, matcher.assign(track)), hourStartMillis, end, arrivals);
        }

        Map<ScheduledArrivals.Group, Integer> seen = new LinkedHashMap<>();
        for (StopArrival arrival : arrivals) {
            seen.merge(new ScheduledArrivals.Group(arrival.routeId(), arrival.directionId(), arrival.stopId()), 1,
                    Integer::sum);
        }
        Set<ScheduledArrivals.Group> groups = new LinkedHashSet<>(seen.keySet());
        groups.addAll(calculator.servedBetween(hourStartMillis, end));

        Map<List<String>, List<StopArrival>> earlier = new HashMap<>();
        List<HourlySummary> summaries = new ArrayList<>();
        for (ScheduledArrivals.Group group : groups) {
            List<String> stop = List.of(group.routeId(), group.stopId());
            List<StopArrival> before = earlier.get(stop);
            if (before == null) {
                before = store.arrivals(feed, group.routeId(), group.stopId(),
                        Math.max(0, hourStartMillis - maxGap.toMillis()), hourStartMillis);
                earlier.put(stop, before);
            }
            List<StopArrival> around = new ArrayList<>(before);
            around.addAll(arrivals);
            WaitFigures figures = calculator.figures(feed, group.routeId(), group.directionId(), group.stopId(),
                    hourStartMillis, end, around);
            summaries.add(new HourlySummary(feed, group.routeId(), group.directionId(), group.stopId(),
                    hourStartMillis, seen.getOrDefault(group, 0), figures.actual(), figures.scheduled()));
        }
        store.finishHour(feed, hourStartMillis, arrivals, summaries, lateMark);
        return new Result(hourStartMillis, arrivals.size(), summaries.size());
    }

    private static void keepInHour(List<StopArrival> found, long from, long to, List<StopArrival> into) {
        for (StopArrival arrival : found) {
            if (arrival.arrivalMillis() >= from && arrival.arrivalMillis() < to) {
                into.add(arrival);
            }
        }
    }

    /** Rebuilds the detector, trip matcher and timetable when the static GTFS has been reloaded. */
    private void refresh() {
        StaticGtfs now = gtfs.get();
        if (now != cachedFor) {
            cachedFor = now;
            detector = new ArrivalDetector(now, radiusMetres);
            matcher = new TripMatcher(now, radiusMetres);
            calculator = new WaitCalculator(now, maxGap);
            // Daylight saving moves clocks by whole hours, so the standard offset sets where hours start.
            offsetMillis = now.timezone().map(zone -> zone.getRules().getStandardOffset(Instant.now())
                    .getTotalSeconds() * 1000L).orElse(0L);
        }
    }
}
