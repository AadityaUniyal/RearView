package io.github.aadityauniyal.rearview.gtfs;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds GTFS zips in memory for tests. */
final class GtfsZips {

    private GtfsZips() {
    }

    static byte[] zip(Map<String, String> files) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** A two-stop line with one trip, which tests then change. */
    static Map<String, String> small() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("agency.txt", "agency_name,agency_url,agency_timezone\nTest buses,https://example.org,Asia/Kolkata\n");
        files.put("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,"
                + "end_date\nWK,1,1,1,1,1,0,0,20260101,20261231\n");
        files.put("routes.txt", "route_id,route_short_name,route_long_name,route_type\nR1,534,Anand Vihar - Mehrauli,3\n");
        files.put("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\nS1,First,28.60,77.20\nS2,Second,28.61,77.21\n");
        files.put("trips.txt", "route_id,service_id,trip_id,direction_id\nR1,WK,T1,0\n");
        files.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1,08:00:00,08:00:30,S1,1\nT1,08:05:00,08:05:00,S2,2\n");
        return files;
    }
}
