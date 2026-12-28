package io.github.aadityauniyal.rearview.gtfs;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads routes.txt, stops.txt, trips.txt and stop_times.txt from a static GTFS zip.
 *
 * <p>The zip is streamed, never extracted, so entry names cannot write anywhere. A file inside it may expand to at
 * most {@link #DEFAULT_MAX_FILE_BYTES} unless the caller allows more, which stops a small zip from expanding
 * without limit. Files may sit in a single folder inside the zip, as some publishers package them.
 */
public final class GtfsReader {

    /** Largest uncompressed size accepted for one file in the zip. */
    public static final long DEFAULT_MAX_FILE_BYTES = 2L << 30;

    private static final List<String> NEEDED = List.of("routes.txt", "stops.txt", "trips.txt", "stop_times.txt");

    private final long maxFileBytes;

    public GtfsReader() {
        this(DEFAULT_MAX_FILE_BYTES);
    }

    public GtfsReader(long maxFileBytes) {
        this.maxFileBytes = maxFileBytes;
    }

    public StaticGtfs read(Path zip) throws IOException {
        try (InputStream in = Files.newInputStream(zip)) {
            return read(in);
        }
    }

    /**
     * Reads a zip from a stream. The files can come in any order, so each needed one is parsed as it is met and
     * the links between them are checked at the end.
     */
    public StaticGtfs read(InputStream zipBytes) throws IOException {
        Map<String, Route> routes = null;
        Map<String, Stop> stops = null;
        Map<String, Trip> trips = null;
        Map<String, List<StopTime>> stopTimes = null;
        Map<String, Integer> problems = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(zipBytes, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = baseName(entry.getName());
                if (entry.isDirectory() || !NEEDED.contains(name)) {
                    continue;
                }
                CsvReader csv = new CsvReader(name, new BufferedReader(new InputStreamReader(
                        new Limited(zip, maxFileBytes, name), StandardCharsets.UTF_8)));
                switch (name) {
                    case "routes.txt" -> routes = readRoutes(csv, problems);
                    case "stops.txt" -> stops = readStops(csv, problems);
                    case "trips.txt" -> trips = readTrips(csv, problems);
                    default -> stopTimes = readStopTimes(csv, problems);
                }
            }
        }
        if (routes == null || stops == null || trips == null || stopTimes == null) {
            List<String> missing = new ArrayList<>();
            if (routes == null) {
                missing.add("routes.txt");
            }
            if (stops == null) {
                missing.add("stops.txt");
            }
            if (trips == null) {
                missing.add("trips.txt");
            }
            if (stopTimes == null) {
                missing.add("stop_times.txt");
            }
            throw new GtfsFormatException("the GTFS zip has no " + String.join(", ", missing));
        }
        return link(routes, stops, trips, stopTimes, problems);
    }

    private static String baseName(String entryName) {
        int slash = Math.max(entryName.lastIndexOf('/'), entryName.lastIndexOf('\\'));
        return entryName.substring(slash + 1);
    }

    private static Map<String, Route> readRoutes(CsvReader csv, Map<String, Integer> problems) throws IOException {
        csv.require("route_id");
        Map<String, Route> routes = new HashMap<>();
        while (csv.next()) {
            String id = csv.get("route_id");
            if (id.isEmpty()) {
                count(problems, "route without an id");
                continue;
            }
            int type = parseInt(csv.get("route_type"), 3);
            if (routes.putIfAbsent(id, new Route(id, csv.get("route_short_name"), csv.get("route_long_name"),
                    type)) != null) {
                count(problems, "duplicate route id");
            }
        }
        return routes;
    }

    private static Map<String, Stop> readStops(CsvReader csv, Map<String, Integer> problems) throws IOException {
        csv.require("stop_id", "stop_lat", "stop_lon");
        Map<String, Stop> stops = new HashMap<>();
        while (csv.next()) {
            String id = csv.get("stop_id");
            double lat;
            double lon;
            try {
                lat = Double.parseDouble(csv.get("stop_lat"));
                lon = Double.parseDouble(csv.get("stop_lon"));
            } catch (NumberFormatException e) {
                // Stations' entrances and generic nodes may have no position; they are not stops a bus serves.
                count(problems, "stop without a position");
                continue;
            }
            if (id.isEmpty() || lat < -90 || lat > 90 || lon < -180 || lon > 180) {
                count(problems, "stop with a bad id or position");
                continue;
            }
            if (stops.putIfAbsent(id, new Stop(id, csv.get("stop_name"), lat, lon)) != null) {
                count(problems, "duplicate stop id");
            }
        }
        return stops;
    }

    private static Map<String, Trip> readTrips(CsvReader csv, Map<String, Integer> problems) throws IOException {
        csv.require("trip_id", "route_id");
        Map<String, Trip> trips = new HashMap<>();
        while (csv.next()) {
            String id = csv.get("trip_id");
            if (id.isEmpty()) {
                count(problems, "trip without an id");
                continue;
            }
            Trip trip = new Trip(id, csv.get("route_id"), csv.get("service_id"),
                    parseInt(csv.get("direction_id"), -1), csv.get("trip_headsign"));
            if (trips.putIfAbsent(id, trip) != null) {
                count(problems, "duplicate trip id");
            }
        }
        return trips;
    }

    private static Map<String, List<StopTime>> readStopTimes(CsvReader csv, Map<String, Integer> problems)
            throws IOException {
        csv.require("trip_id", "stop_id", "stop_sequence");
        Map<String, List<StopTime>> byTrip = new HashMap<>();
        while (csv.next()) {
            int sequence = parseInt(csv.get("stop_sequence"), -1);
            int arrival;
            int departure;
            try {
                arrival = parseTime(csv.get("arrival_time"));
                departure = parseTime(csv.get("departure_time"));
            } catch (IllegalArgumentException e) {
                count(problems, "stop time with an unreadable time");
                continue;
            }
            if (arrival == StopTime.NO_TIME) {
                arrival = departure;
            }
            if (departure == StopTime.NO_TIME) {
                departure = arrival;
            }
            if (sequence < 0) {
                count(problems, "stop time without a sequence");
                continue;
            }
            byTrip.computeIfAbsent(csv.get("trip_id"), k -> new ArrayList<>())
                    .add(new StopTime(csv.get("stop_id"), sequence, arrival, departure));
        }
        return byTrip;
    }

    private static StaticGtfs link(Map<String, Route> routes, Map<String, Stop> stops, Map<String, Trip> trips,
            Map<String, List<StopTime>> stopTimes, Map<String, Integer> problems) {
        trips.values().removeIf(trip -> {
            if (!routes.containsKey(trip.routeId())) {
                count(problems, "trip on an unknown route");
                return true;
            }
            return false;
        });
        Map<String, List<StopTime>> linked = new HashMap<>();
        for (Map.Entry<String, List<StopTime>> e : stopTimes.entrySet()) {
            if (!trips.containsKey(e.getKey())) {
                count(problems, "stop times for an unknown trip");
                continue;
            }
            List<StopTime> times = new ArrayList<>();
            for (StopTime time : e.getValue()) {
                if (stops.containsKey(time.stopId())) {
                    times.add(time);
                } else {
                    count(problems, "stop time at an unknown stop");
                }
            }
            times.sort(Comparator.comparingInt(StopTime::sequence));
            linked.put(e.getKey(), List.copyOf(times));
        }
        return new StaticGtfs(routes, stops, trips, linked, problems);
    }

    /** Parses H:MM:SS or HH:MM:SS, where hours may pass 23; empty means no time. */
    static int parseTime(String text) {
        if (text.isEmpty()) {
            return StopTime.NO_TIME;
        }
        String[] parts = text.split(":", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("not a time: " + text);
        }
        int hours = Integer.parseInt(parts[0]);
        int minutes = Integer.parseInt(parts[1]);
        int seconds = Integer.parseInt(parts[2]);
        if (hours < 0 || hours > 47 || minutes < 0 || minutes > 59 || seconds < 0 || seconds > 59) {
            throw new IllegalArgumentException("not a time: " + text);
        }
        return hours * 3600 + minutes * 60 + seconds;
    }

    private static int parseInt(String text, int fallback) {
        if (text.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static void count(Map<String, Integer> problems, String kind) {
        problems.merge(kind, 1, Integer::sum);
    }

    /** Fails a read that passes a byte limit, so one file cannot expand without bound. */
    private static final class Limited extends FilterInputStream {

        private final long limit;
        private final String name;
        private long count;

        Limited(InputStream in, long limit, String name) {
            super(in);
            this.limit = limit;
            this.name = name;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                add(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                add(n);
            }
            return n;
        }

        @Override
        public void close() {
            // The zip stream stays open for the next entry.
        }

        private void add(long n) throws GtfsFormatException {
            count += n;
            if (count > limit) {
                throw new GtfsFormatException(name + " expands past " + limit + " bytes");
            }
        }
    }
}
