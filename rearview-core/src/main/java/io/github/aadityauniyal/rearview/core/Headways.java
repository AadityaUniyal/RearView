package io.github.aadityauniyal.rearview.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Turns arrivals into headways, per route, direction and stop.
 *
 * <p>A gap longer than {@code maxGap} is a break in service, such as the night, and not a headway: counting it
 * would make the first bus of the morning look like a seven-hour wait. Choose it above the longest gap the
 * timetable plans, so a long wait caused by a breakdown is still counted.
 *
 * <p>Two arrivals at the same moment give a headway of zero: buses bunched together, which is exactly what the
 * average wait should punish. Exact repeats of one arrival, as overlapping detection runs can produce, are counted
 * once.
 */
public final class Headways {

    private Headways() {
    }

    private record Group(int feed, String routeId, int directionId, String stopId) {
    }

    private static final Comparator<Group> GROUP_ORDER = Comparator.comparingInt(Group::feed)
            .thenComparing(Group::routeId).thenComparingInt(Group::directionId).thenComparing(Group::stopId);

    /** Headways from arrivals in any order, grouped and then oldest first within each group. */
    public static List<Headway> of(List<StopArrival> arrivals, Duration maxGap) {
        if (maxGap.isNegative() || maxGap.isZero()) {
            throw new IllegalArgumentException("the longest gap must be positive");
        }
        Map<Group, List<StopArrival>> groups = new TreeMap<>(GROUP_ORDER);
        for (StopArrival arrival : new LinkedHashSet<>(arrivals)) {
            groups.computeIfAbsent(new Group(arrival.feed(), arrival.routeId(), arrival.directionId(),
                    arrival.stopId()), k -> new ArrayList<>()).add(arrival);
        }
        long maxGapMillis = maxGap.toMillis();
        List<Headway> out = new ArrayList<>();
        for (Map.Entry<Group, List<StopArrival>> entry : groups.entrySet()) {
            List<StopArrival> sorted = new ArrayList<>(entry.getValue());
            sorted.sort(Comparator.comparingLong(StopArrival::arrivalMillis).thenComparing(StopArrival::vehicleId)
                    .thenComparing(StopArrival::tripId));
            Group group = entry.getKey();
            for (int i = 1; i < sorted.size(); i++) {
                StopArrival previous = sorted.get(i - 1);
                StopArrival next = sorted.get(i);
                if (next.arrivalMillis() - previous.arrivalMillis() > maxGapMillis) {
                    continue;
                }
                out.add(new Headway(group.feed(), group.routeId(), group.directionId(), group.stopId(),
                        previous.arrivalMillis(), next.arrivalMillis(), previous.vehicleId(), next.vehicleId()));
            }
        }
        return out;
    }
}
