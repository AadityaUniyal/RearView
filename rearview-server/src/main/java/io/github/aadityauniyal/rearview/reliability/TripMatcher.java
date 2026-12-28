package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.gtfs.ServiceDay;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import io.github.aadityauniyal.rearview.sim.Geo;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Ties a bus that gives no trip id to a scheduled trip, from the stops it passes and when.
 *
 * <p>A bus's visits are the stops its pings come within the radius of. A trip explains a run of visits when they
 * are stops of that trip in its order, the bus is at most {@link #EARLIEST_MILLIS} early and
 * {@link #LATEST_MILLIS} late against the trip's timetable at each, and its lateness changes by at most
 * {@link #DRIFT_MILLIS} from one visit to the next. Visits that do not fit are passed over, up to
 * {@link #MAX_SKIPPED} in a row. Starting from its earliest visit, the bus is given the trip that explains the
 * most visits, if that is at least {@link #MIN_STOPS}, then matching starts again after the last visit it
 * explained, so a bus can run several trips in turn.
 *
 * <p>Wrong matches would put buses on the wrong route, so ties are refused: if trips of two different routes or
 * directions explain as many visits, the visit is left unmatched. Between trips of the same route and direction,
 * which share their stops, the one whose timetable is closest wins. That choice can be a neighbouring trip of the
 * right one, which changes no headway. A ping that names a route but no trip is matched only to that route's trips.
 *
 * <p>The timetable is placed in time with the feed's time zone, so a feed without one is not matched.
 */
public final class TripMatcher {

    /** The fewest stops a trip must explain before a bus is put on it. */
    public static final int MIN_STOPS = 3;

    /** How early against its timetable a bus may be. */
    public static final long EARLIEST_MILLIS = 10 * 60_000L;

    /** How late against its timetable a bus may be. */
    public static final long LATEST_MILLIS = 30 * 60_000L;

    /** How much a bus's lateness may change between two stops it is seen at. */
    public static final long DRIFT_MILLIS = 10 * 60_000L;

    /** Visits in a row that a trip may pass over before it stops explaining the bus. */
    public static final int MAX_SKIPPED = 3;

    private static final double METRES_PER_DEGREE = Geo.metres(0, 0, 1, 0);

    /** A trip's call at a stop: the trip, the stop's index in it and its scheduled arrival in the service day. */
    private record Call(String tripId, int index, int seconds) {
    }

    /** A bus within the radius of a stop: when it was first seen there, and which ping that was. */
    private record Visit(String stopId, long millis, int ping) {
    }

    /** How well one trip, on one service day, explains a run of visits. */
    private record Fit(Trip trip, int visits, int lastVisit, long totalDelay) {
    }

    private final StaticGtfs gtfs;
    private final double radiusMetres;
    private final Optional<ZoneId> zone;
    private final Map<String, List<Call>> callsAt = new HashMap<>();
    private final Map<Long, List<Stop>> grid = new HashMap<>();
    private final double cellMetres;
    private final double cosLatitude;

    public TripMatcher(StaticGtfs gtfs, double radiusMetres) {
        if (!(radiusMetres > 0)) {
            throw new IllegalArgumentException("radius must be positive");
        }
        this.gtfs = gtfs;
        this.radiusMetres = radiusMetres;
        this.zone = gtfs.timezone();
        this.cellMetres = radiusMetres;
        this.cosLatitude = Math.cos(Math.toRadians(gtfs.stops().values().stream()
                .mapToDouble(Stop::latitude).average().orElse(0)));
        for (Map.Entry<String, List<StopTime>> e : gtfs.stopTimes().entrySet()) {
            List<StopTime> times = e.getValue();
            for (int i = 0; i < times.size(); i++) {
                if (times.get(i).arrivalSeconds() != StopTime.NO_TIME) {
                    callsAt.computeIfAbsent(times.get(i).stopId(), k -> new ArrayList<>())
                            .add(new Call(e.getKey(), i, times.get(i).arrivalSeconds()));
                }
            }
        }
        for (List<Call> calls : callsAt.values()) {
            calls.sort(Comparator.comparingInt(Call::seconds).thenComparing(Call::tripId));
        }
        for (Stop stop : gtfs.stops().values()) {
            grid.computeIfAbsent(cell(stop.latitude(), stop.longitude()), k -> new ArrayList<>()).add(stop);
        }
    }

    /**
     * One vehicle's pings, oldest first, with each ping that has no trip and falls within a matched trip given
     * that trip's id and route. Pings that already name a trip, and pings no trip explains, come back unchanged.
     */
    public List<Ping> assign(List<Ping> track) {
        List<Ping> out = new ArrayList<>(track);
        if (zone.isEmpty()) {
            return out;
        }
        List<Visit> visits = visits(track);
        int i = 0;
        while (i < visits.size()) {
            Optional<Fit> best = bestFrom(visits, i, track);
            if (best.isEmpty()) {
                i++;
                continue;
            }
            Fit fit = best.get();
            for (int p = visits.get(i).ping(); p <= visits.get(fit.lastVisit()).ping(); p++) {
                Ping ping = track.get(p);
                if (ping.tripId().isEmpty()) {
                    out.set(p, new Ping(ping.feed(), ping.vehicleId(), ping.timestampMillis(), ping.latitudeE6(),
                            ping.longitudeE6(), ping.bearingCentidegrees(), ping.speedCmPerSecond(),
                            fit.trip().routeId(), fit.trip().id(), ping.receivedAtMillis(),
                            ping.timestampFromHeader()));
                }
            }
            i = fit.lastVisit() + 1;
        }
        return out;
    }

    /** The stops the trip-less pings come within the radius of, each counted from the first ping near it. */
    private List<Visit> visits(List<Ping> track) {
        List<Visit> visits = new ArrayList<>();
        Set<String> near = Set.of();
        for (int p = 0; p < track.size(); p++) {
            Ping ping = track.get(p);
            if (!ping.tripId().isEmpty()) {
                near = Set.of();
                continue;
            }
            Set<String> now = new HashSet<>();
            long centre = cell(ping.latitude(), ping.longitude());
            int cx = (int) (centre >> 32);
            int cy = (int) centre;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (Stop stop : grid.getOrDefault(key(cx + dx, cy + dy), List.of())) {
                        if (Geo.metres(ping.latitude(), ping.longitude(), stop.latitude(), stop.longitude())
                                <= radiusMetres) {
                            now.add(stop.id());
                        }
                    }
                }
            }
            // A stop counts once per stay: only stops the previous ping was not already near are new visits.
            Set<String> before = near;
            for (String stopId : now.stream().filter(id -> !before.contains(id)).sorted().toList()) {
                visits.add(new Visit(stopId, ping.timestampMillis(), p));
            }
            near = now;
        }
        return visits;
    }

    /** The trip that explains the most visits from visit {@code i} on, if it explains enough and nothing ties. */
    private Optional<Fit> bestFrom(List<Visit> visits, int i, List<Ping> track) {
        Visit first = visits.get(i);
        String onlyRoute = track.get(first.ping()).routeId();
        Map<String, Fit> bestByPattern = new HashMap<>();
        LocalDate local = Instant.ofEpochMilli(first.millis()).atZone(zone.get()).toLocalDate();
        for (int back = 0; back <= 2; back++) {
            LocalDate date = local.minusDays(back);
            long dayStart = ServiceDay.start(date, zone.get()).toEpochMilli();
            List<Call> calls = callsAt.getOrDefault(first.stopId(), List.of());
            // Calls the bus could be at: scheduled no more than LATEST before it, nor EARLIEST after it.
            int from = lowerBound(calls, (int) Math.floorDiv(first.millis() - dayStart - LATEST_MILLIS, 1000));
            long upTo = first.millis() - dayStart + EARLIEST_MILLIS;
            for (int c = from; c < calls.size() && calls.get(c).seconds() * 1000L <= upTo; c++) {
                Call call = calls.get(c);
                Trip trip = gtfs.trips().get(call.tripId());
                if (trip == null || !gtfs.runsOn(trip.id(), date)
                        || (!onlyRoute.isEmpty() && !onlyRoute.equals(trip.routeId()))) {
                    continue;
                }
                Fit fit = walk(visits, i, trip, call.index(), dayStart);
                String pattern = trip.routeId() + "\u0000" + trip.directionId();
                Fit held = bestByPattern.get(pattern);
                if (held == null || fit.visits() > held.visits()
                        || (fit.visits() == held.visits() && fit.totalDelay() < held.totalDelay())) {
                    bestByPattern.put(pattern, fit);
                }
            }
        }
        Fit best = null;
        boolean tied = false;
        for (Fit fit : bestByPattern.values()) {
            if (best == null || fit.visits() > best.visits()) {
                best = fit;
                tied = false;
            } else if (fit.visits() == best.visits()) {
                tied = true;
            }
        }
        if (best == null || tied || best.visits() < MIN_STOPS) {
            return Optional.empty();
        }
        return Optional.of(best);
    }

    /** How many visits from {@code i} on a trip explains, starting with visit i at the trip's stop {@code index}. */
    private Fit walk(List<Visit> visits, int i, Trip trip, int index, long dayStart) {
        List<StopTime> times = gtfs.stopTimes(trip.id());
        long delay = visits.get(i).millis() - (dayStart + times.get(index).arrivalSeconds() * 1000L);
        long totalDelay = Math.abs(delay);
        int explained = 1;
        int last = i;
        int at = index;
        int skipped = 0;
        for (int j = i + 1; j < visits.size() && at < times.size() - 1 && skipped < MAX_SKIPPED; j++) {
            Visit visit = visits.get(j);
            int next = -1;
            for (int k = at + 1; k < times.size(); k++) {
                if (times.get(k).stopId().equals(visit.stopId())) {
                    next = k;
                    break;
                }
            }
            boolean fits = false;
            long nextDelay = delay;
            if (next >= 0) {
                StopTime time = times.get(next);
                if (time.arrivalSeconds() == StopTime.NO_TIME) {
                    fits = true;
                } else {
                    nextDelay = visit.millis() - (dayStart + time.arrivalSeconds() * 1000L);
                    fits = nextDelay >= -EARLIEST_MILLIS && nextDelay <= LATEST_MILLIS
                            && Math.abs(nextDelay - delay) <= DRIFT_MILLIS;
                }
            }
            if (fits) {
                explained++;
                last = j;
                at = next;
                delay = nextDelay;
                totalDelay += Math.abs(delay);
                skipped = 0;
            } else {
                skipped++;
            }
        }
        return new Fit(trip, explained, last, totalDelay);
    }

    private static int lowerBound(List<Call> calls, int seconds) {
        int lo = 0;
        int hi = calls.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (calls.get(mid).seconds() < seconds) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private long cell(double latitude, double longitude) {
        int cx = (int) Math.floor(longitude * METRES_PER_DEGREE * cosLatitude / cellMetres);
        int cy = (int) Math.floor(latitude * METRES_PER_DEGREE / cellMetres);
        return key(cx, cy);
    }

    private static long key(int cx, int cy) {
        return ((long) cx << 32) | (cy & 0xFFFFFFFFL);
    }
}
