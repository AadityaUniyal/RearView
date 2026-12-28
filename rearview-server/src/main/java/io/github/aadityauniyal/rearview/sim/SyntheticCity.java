package io.github.aadityauniyal.rearview.sim;

import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.ServiceCalendar;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * A made-up city's static GTFS: straight bus lines crossing a centre point at different angles, with stops about
 * every 500 m and trips in both directions at a fixed headway. It gives the simulator and the tests a network to
 * run on without any publisher's data.
 */
public final class SyntheticCity {

    /** Seconds a bus is scheduled to stand at each stop. */
    static final int DWELL_SECONDS = 20;

    /** Scheduled running speed between stops, metres per second (18 km/h). */
    static final double SCHEDULED_SPEED = 5.0;

    private SyntheticCity() {
    }

    /**
     * @param seed            makes the city reproducible
     * @param centreLat       centre of the city
     * @param centreLon       centre of the city
     * @param routes          number of lines
     * @param stopsPerRoute   stops on each line
     * @param headwayMinutes  minutes between trips in each direction
     * @param firstHour       hour of the first departure
     * @param lastHour        hour after which no trip departs
     */
    public static StaticGtfs generate(long seed, double centreLat, double centreLon, int routes, int stopsPerRoute,
            int headwayMinutes, int firstHour, int lastHour) {
        if (routes < 1 || stopsPerRoute < 2 || headwayMinutes < 1 || firstHour < 0 || lastHour <= firstHour
                || lastHour > 30) {
            throw new IllegalArgumentException("not a usable city");
        }
        SplittableRandom random = new SplittableRandom(seed);
        Map<String, Route> routeMap = new HashMap<>();
        Map<String, Stop> stops = new HashMap<>();
        Map<String, Trip> trips = new HashMap<>();
        Map<String, List<StopTime>> stopTimes = new HashMap<>();
        for (int r = 0; r < routes; r++) {
            String routeId = "R" + (r + 1);
            routeMap.put(routeId, new Route(routeId, String.valueOf(100 + r + 1), "Line " + (r + 1), 3));
            double angle = Math.PI * r / routes + random.nextDouble(-0.1, 0.1);
            List<Stop> line = new ArrayList<>();
            double along = -250.0 * (stopsPerRoute - 1);
            for (int s = 0; s < stopsPerRoute; s++) {
                double side = random.nextDouble(-60, 60);
                double east = along * Math.cos(angle) - side * Math.sin(angle);
                double north = along * Math.sin(angle) + side * Math.cos(angle);
                double[] p = Geo.offset(centreLat, centreLon, east, north);
                Stop stop = new Stop(routeId + "-S" + (s + 1), "Line " + (r + 1) + " stop " + (s + 1), p[0], p[1]);
                stops.put(stop.id(), stop);
                line.add(stop);
                along += random.nextDouble(350, 650);
            }
            for (int direction = 0; direction < 2; direction++) {
                List<Stop> order = new ArrayList<>(line);
                if (direction == 1) {
                    java.util.Collections.reverse(order);
                }
                int n = 0;
                for (int start = firstHour * 3600; start < lastHour * 3600; start += headwayMinutes * 60) {
                    String tripId = routeId + "-" + direction + "-" + (++n);
                    trips.put(tripId, new Trip(tripId, routeId, "DAILY", direction, order.get(order.size() - 1)
                            .name()));
                    stopTimes.put(tripId, schedule(order, start));
                }
            }
        }
        ServiceCalendar.Builder calendar = ServiceCalendar.builder();
        calendar.weekly("DAILY", EnumSet.allOf(DayOfWeek.class), LocalDate.of(2000, 1, 1), LocalDate.of(2099, 12, 31));
        // No time zone: the caller says where the city is with withTimezone, as the simulator is told its day.
        return new StaticGtfs(routeMap, stops, trips, stopTimes, Map.of(), Optional.empty(), calendar.build());
    }

    private static List<StopTime> schedule(List<Stop> order, int start) {
        List<StopTime> times = new ArrayList<>();
        int clock = start;
        for (int i = 0; i < order.size(); i++) {
            Stop stop = order.get(i);
            if (i > 0) {
                Stop previous = order.get(i - 1);
                double metres = Geo.metres(previous.latitude(), previous.longitude(), stop.latitude(),
                        stop.longitude());
                clock += (int) Math.round(metres / SCHEDULED_SPEED);
            }
            int departure = i == 0 || i == order.size() - 1 ? clock : clock + DWELL_SECONDS;
            times.add(new StopTime(stop.id(), i + 1, clock, departure));
            clock = departure;
        }
        return List.copyOf(times);
    }
}
