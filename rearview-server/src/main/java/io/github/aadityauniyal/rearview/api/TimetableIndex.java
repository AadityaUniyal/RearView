package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * A city's routes in the order people expect, and each route's stops per direction, worked out once per version
 * of its static GTFS.
 *
 * <p>A route's trips in one direction can call at different stops: short workings, and branches. Its stops in a
 * direction are those of its most common pattern, the stop sequence most of its trips follow; ties go to the
 * longer pattern, then to the one whose first trip id sorts first.
 */
public final class TimetableIndex {

    private static final ZoneId UTC = ZoneId.of("UTC");

    /** A route's stops in one direction. */
    public record Direction(int directionId, String headsign, List<String> stopIds) {
    }

    private final StaticGtfs gtfs;
    private final List<Route> routes;
    private final Map<String, List<Direction>> directions = new HashMap<>();
    private final Map<String, Set<String>> stopsOnRoute = new HashMap<>();

    public TimetableIndex(StaticGtfs gtfs) {
        this.gtfs = gtfs;
        this.routes = gtfs.routes().values().stream()
                .sorted(Comparator.comparing(Route::displayName, TimetableIndex::natural).thenComparing(Route::id))
                .toList();
        Map<String, Map<Integer, Map<List<String>, List<Trip>>>> patterns = new HashMap<>();
        for (Trip trip : gtfs.trips().values()) {
            List<String> stops = gtfs.stopTimes(trip.id()).stream().map(StopTime::stopId).toList();
            if (stops.isEmpty() || !gtfs.routes().containsKey(trip.routeId())) {
                continue;
            }
            stopsOnRoute.computeIfAbsent(trip.routeId(), k -> new HashSet<>()).addAll(stops);
            // Direction 0, then 1, then trips that give none (-1), which sort last.
            patterns.computeIfAbsent(trip.routeId(), k -> new TreeMap<>(
                    Comparator.comparingInt((Integer d) -> d < 0 ? Integer.MAX_VALUE : d)))
                    .computeIfAbsent(trip.directionId(), k -> new HashMap<>())
                    .computeIfAbsent(stops, k -> new ArrayList<>()).add(trip);
        }
        patterns.forEach((routeId, byDirection) -> {
            List<Direction> list = new ArrayList<>();
            byDirection.forEach((direction, byStops) -> {
                Map.Entry<List<String>, List<Trip>> best = byStops.entrySet().stream()
                        .min(Comparator.<Map.Entry<List<String>, List<Trip>>>comparingInt(e -> -e.getValue().size())
                                .thenComparingInt(e -> -e.getKey().size())
                                .thenComparing(e -> firstTrip(e.getValue()).id()))
                        .orElseThrow();
                list.add(new Direction(direction, firstTrip(best.getValue()).headsign(), best.getKey()));
            });
            directions.put(routeId, List.copyOf(list));
        });
    }

    public StaticGtfs gtfs() {
        return gtfs;
    }

    /** The zone the city's hours are counted in: its timetable's, or UTC where the timetable names none. */
    public ZoneId zone() {
        return gtfs.timezone().orElse(UTC);
    }

    /** Every route, by its name as people read it, with numbers in number order: 2 before 10. */
    public List<Route> routes() {
        return routes;
    }

    /** A route's directions, 0 then 1, or one with no direction; empty for an unknown route. */
    public Optional<List<Direction>> directions(String routeId) {
        if (!gtfs.routes().containsKey(routeId)) {
            return Optional.empty();
        }
        return Optional.of(directions.getOrDefault(routeId, List.of()));
    }

    /** Whether any trip of a route calls at a stop, in any direction or pattern. */
    public boolean serves(String routeId, String stopId) {
        return stopsOnRoute.getOrDefault(routeId, Set.of()).contains(stopId);
    }

    private static Trip firstTrip(List<Trip> trips) {
        return trips.stream().min(Comparator.comparing(Trip::id)).orElseThrow();
    }

    /** Compares runs of digits by their value and everything else by character, so "2A" < "10" < "10A". */
    static int natural(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i);
            char y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int ei = i;
                int ej = j;
                while (ei < a.length() && Character.isDigit(a.charAt(ei))) {
                    ei++;
                }
                while (ej < b.length() && Character.isDigit(b.charAt(ej))) {
                    ej++;
                }
                String da = a.substring(i, ei).replaceFirst("^0+(?=.)", "");
                String db = b.substring(j, ej).replaceFirst("^0+(?=.)", "");
                int c = da.length() != db.length() ? Integer.compare(da.length(), db.length()) : da.compareTo(db);
                if (c != 0) {
                    return c;
                }
                i = ei;
                j = ej;
            } else {
                int c = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (c != 0) {
                    return c;
                }
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
}
