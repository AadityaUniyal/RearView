package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.StopArrival;
import io.github.aadityauniyal.rearview.gtfs.ServiceDay;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * When the timetable says buses reach a stop, as instants, for comparing with what really happened.
 *
 * <p>Only a feed with a time zone and a calendar of its own can say this: without the zone the times cannot be
 * placed, and without the calendar weekend and holiday service would be guessed. Such feeds get headway figures
 * without an excess wait.
 */
public final class ScheduledArrivals {

    /** GTFS stop times may run to 47:59:59, so a trip can still be running two service days after its date. */
    private static final int DAYS_BACK = 2;

    /** A route and direction serving a stop. */
    public record Group(String routeId, int directionId, String stopId) {
    }

    private record Call(String tripId, String serviceId, int sequence, int arrivalSeconds) {
    }

    private final StaticGtfs gtfs;
    private final ZoneId zone;
    private final Map<Group, List<Call>> calls = new HashMap<>();

    private ScheduledArrivals(StaticGtfs gtfs, ZoneId zone) {
        this.gtfs = gtfs;
        this.zone = zone;
        for (Trip trip : gtfs.trips().values()) {
            for (StopTime time : gtfs.stopTimes(trip.id())) {
                if (time.arrivalSeconds() == StopTime.NO_TIME) {
                    continue;
                }
                calls.computeIfAbsent(new Group(trip.routeId(), trip.directionId(), time.stopId()),
                        k -> new ArrayList<>()).add(new Call(trip.id(), trip.serviceId(), time.sequence(),
                                time.arrivalSeconds()));
            }
        }
    }

    /** The timetable of a feed that has a time zone and its own calendar; empty otherwise. */
    public static Optional<ScheduledArrivals> of(StaticGtfs gtfs) {
        if (gtfs.timezone().isEmpty() || gtfs.calendar().isAssumed()) {
            return Optional.empty();
        }
        return Optional.of(new ScheduledArrivals(gtfs, gtfs.timezone().get()));
    }

    /** Every route, direction and stop the timetable serves at least once in {@code [fromMillis, toMillis)}. */
    public List<Group> servedBetween(long fromMillis, long toMillis) {
        List<Group> out = new ArrayList<>();
        for (Group group : calls.keySet()) {
            if (!between(0, group.routeId(), group.directionId(), group.stopId(), fromMillis, toMillis).isEmpty()) {
                out.add(group);
            }
        }
        return out;
    }

    /**
     * Scheduled arrivals of one route and direction at one stop in {@code [fromMillis, toMillis)}, as arrivals
     * whose trip id and vehicle id are both the trip's id.
     */
    public List<StopArrival> between(int feed, String routeId, int directionId, String stopId, long fromMillis,
            long toMillis) {
        List<Call> here = calls.getOrDefault(new Group(routeId, directionId, stopId), List.of());
        List<StopArrival> out = new ArrayList<>();
        if (here.isEmpty() || fromMillis >= toMillis) {
            return out;
        }
        LocalDate first = Instant.ofEpochMilli(fromMillis).atZone(zone).toLocalDate().minusDays(DAYS_BACK);
        LocalDate last = Instant.ofEpochMilli(toMillis).atZone(zone).toLocalDate();
        for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
            long start = ServiceDay.start(date, zone).toEpochMilli();
            for (Call call : here) {
                long at = start + call.arrivalSeconds() * 1000L;
                if (at >= fromMillis && at < toMillis && gtfs.calendar().runsOn(call.serviceId(), date)) {
                    out.add(new StopArrival(feed, routeId, directionId, stopId, call.sequence(), call.tripId(),
                            call.tripId(), at));
                }
            }
        }
        return out;
    }
}
