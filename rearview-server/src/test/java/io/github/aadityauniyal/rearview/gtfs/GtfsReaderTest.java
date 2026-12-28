package io.github.aadityauniyal.rearview.gtfs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GtfsReaderTest {

    private static StaticGtfs read(Map<String, String> files) throws IOException {
        return new GtfsReader().read(new ByteArrayInputStream(GtfsZips.zip(files)));
    }

    @Test
    void readsTheFourFiles() throws IOException {
        StaticGtfs gtfs = read(GtfsZips.small());
        assertEquals("534", gtfs.routes().get("R1").displayName());
        assertEquals(3, gtfs.routes().get("R1").type());
        assertEquals(28.61, gtfs.stops().get("S2").latitude(), 1e-9);
        assertEquals(0, gtfs.trips().get("T1").directionId());
        List<StopTime> times = gtfs.stopTimes("T1");
        assertEquals(List.of(new StopTime("S1", 1, 8 * 3600, 8 * 3600 + 30), new StopTime("S2", 2, 8 * 3600 + 300,
                8 * 3600 + 300)), times);
        assertTrue(gtfs.problems().isEmpty());
        assertEquals(List.of(), gtfs.stopTimes("nope"));
    }

    @Test
    void handlesQuotesBomCrlfAndColumnOrder() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.put("stops.txt", "\uFEFFstop_lon,stop_lat,stop_id,stop_name,extra\r\n"
                + "77.20,28.60,S1,\"Kashmere Gate, \"\"ISBT\"\"\",x\r\n"
                + "\r\n"
                + "77.21,28.61,S2,\"Line one\nline two\",y\r\n");
        StaticGtfs gtfs = read(files);
        assertEquals("Kashmere Gate, \"ISBT\"", gtfs.stops().get("S1").name());
        assertEquals("Line one\nline two", gtfs.stops().get("S2").name());
        assertEquals(77.21, gtfs.stops().get("S2").longitude(), 1e-9);
    }

    @Test
    void timesPastMidnightAndMissingTimes() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1,23:58:00,,S1,1\nT1,24:03:10,24:03:10,S2,2\nT1,,,S1,3\n");
        List<StopTime> times = read(files).stopTimes("T1");
        assertEquals(23 * 3600 + 58 * 60, times.get(0).departureSeconds());
        assertEquals(24 * 3600 + 3 * 60 + 10, times.get(1).arrivalSeconds());
        assertEquals(StopTime.NO_TIME, times.get(2).arrivalSeconds());
        assertTrue(times.get(1).hasTimes());
        assertTrue(!times.get(2).hasTimes());
    }

    @Test
    void sortsStopTimesBySequence() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1,08:05:00,08:05:00,S2,20\nT1,08:00:00,08:00:00,S1,10\n");
        assertEquals("S1", read(files).stopTimes("T1").get(0).stopId());
    }

    @Test
    void acceptsFilesInsideOneFolder() throws IOException {
        Map<String, String> nested = new LinkedHashMap<>();
        GtfsZips.small().forEach((name, text) -> nested.put("delhi_gtfs/" + name, text));
        nested.put("delhi_gtfs/agency.txt", "agency_name\nX\n");
        StaticGtfs gtfs = read(nested);
        assertEquals(1, gtfs.trips().size());
        assertEquals(Map.of("no usable agency time zone", 1), gtfs.problems());
    }

    @Test
    void skipsAndCountsBrokenRows() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.put("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\nS1,First,28.60,77.20\nS2,Second,28.61,77.21\n"
                + "S3,No fix,,\nS4,Far,123,77\nS1,Again,1,1\n");
        files.put("trips.txt", "route_id,service_id,trip_id\nR1,WK,T1\nR9,WK,T2\n");
        files.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1,08:00:00,08:00:00,S1,1\nT1,08:05:00,08:05:00,S9,2\nT1,8h,8h,S2,3\nT2,09:00:00,09:00:00,S1,1\n"
                + "T1,08:09:00,08:09:00,S2,\n");
        StaticGtfs gtfs = read(files);
        assertEquals(Map.of(
                "stop without a position", 1,
                "stop with a bad id or position", 1,
                "duplicate stop id", 1,
                "trip on an unknown route", 1,
                "stop time at an unknown stop", 1,
                "stop time with an unreadable time", 1,
                "stop time without a sequence", 1,
                "stop times for an unknown trip", 1), gtfs.problems());
        assertEquals(1, gtfs.stopTimes("T1").size());
        assertEquals(-1, gtfs.trips().get("T1").directionId());
        assertEquals("First", gtfs.stops().get("S1").name());
    }

    @Test
    void namesMissingFilesAndColumns() {
        Map<String, String> noStops = GtfsZips.small();
        noStops.remove("stops.txt");
        noStops.remove("trips.txt");
        GtfsFormatException missing = assertThrows(GtfsFormatException.class, () -> read(noStops));
        assertEquals("the GTFS zip has no stops.txt, trips.txt", missing.getMessage());

        Map<String, String> noColumn = GtfsZips.small();
        noColumn.put("stops.txt", "stop_id,stop_name,stop_lat\nS1,First,28.6\n");
        GtfsFormatException column = assertThrows(GtfsFormatException.class, () -> read(noColumn));
        assertEquals("stops.txt has no stop_lon column", column.getMessage());

        Map<String, String> unclosed = GtfsZips.small();
        unclosed.put("routes.txt", "route_id,route_short_name\nR1,\"534\n");
        assertTrue(assertThrows(GtfsFormatException.class, () -> read(unclosed)).getMessage()
                .contains("unclosed quote"));
    }

    @Test
    void refusesAFileThatExpandsPastTheLimit() {
        Map<String, String> files = GtfsZips.small();
        files.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1,08:00:00,08:00:00,S1,1\n".repeat(1000));
        GtfsReader reader = new GtfsReader(4096);
        GtfsFormatException e = assertThrows(GtfsFormatException.class,
                () -> reader.read(new ByteArrayInputStream(GtfsZips.zip(files))));
        assertTrue(e.getMessage().contains("stop_times.txt expands past 4096 bytes"));
    }

    @Test
    void parsesTimes() {
        assertEquals(0, GtfsReader.parseTime("0:00:00"));
        assertEquals(5 * 3600 + 7, GtfsReader.parseTime("5:00:07"));
        assertEquals(StopTime.NO_TIME, GtfsReader.parseTime(""));
        assertThrows(IllegalArgumentException.class, () -> GtfsReader.parseTime("08:60:00"));
        assertThrows(IllegalArgumentException.class, () -> GtfsReader.parseTime("08:00"));
        assertThrows(IllegalArgumentException.class, () -> GtfsReader.parseTime("ab:00:00"));
    }

    @Test
    void readsTheTimeZoneAndWhichDaysEachServiceRuns() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.put("calendar_dates.txt", "service_id,date,exception_type\n"
                + "WK,20260126,2\n" // Republic Day, a Monday: no weekday service
                + "WK,20260131,1\n" // a Saturday with weekday service added
                + "HOLIDAY,20260126,1\n");
        StaticGtfs gtfs = read(files);
        assertEquals(Optional.of(ZoneId.of("Asia/Kolkata")), gtfs.timezone());
        ServiceCalendar calendar = gtfs.calendar();
        assertTrue(calendar.runsOn("WK", LocalDate.of(2026, 1, 27)));
        assertFalse(calendar.runsOn("WK", LocalDate.of(2026, 1, 25)), "a Sunday");
        assertFalse(calendar.runsOn("WK", LocalDate.of(2026, 1, 26)), "removed by calendar_dates.txt");
        assertTrue(calendar.runsOn("WK", LocalDate.of(2026, 1, 31)), "added by calendar_dates.txt");
        assertFalse(calendar.runsOn("WK", LocalDate.of(2027, 1, 4)), "after the end date");
        assertTrue(calendar.runsOn("HOLIDAY", LocalDate.of(2026, 1, 26)));
        assertFalse(calendar.runsOn("HOLIDAY", LocalDate.of(2026, 1, 27)));
        assertFalse(calendar.runsOn("nope", LocalDate.of(2026, 1, 27)));
        assertTrue(gtfs.runsOn("T1", LocalDate.of(2026, 1, 27)));
        assertFalse(gtfs.runsOn("T1", LocalDate.of(2026, 1, 26)));
        assertTrue(gtfs.problems().isEmpty(), gtfs.problems().toString());
    }

    @Test
    void aFeedWithOnlyCalendarDatesWorks() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.remove("calendar.txt");
        files.put("calendar_dates.txt", "service_id,date,exception_type\nWK,20260301,1\n");
        StaticGtfs gtfs = read(files);
        assertTrue(gtfs.runsOn("T1", LocalDate.of(2026, 3, 1)));
        assertFalse(gtfs.runsOn("T1", LocalDate.of(2026, 3, 2)));
        assertFalse(gtfs.calendar().isAssumed());
    }

    @Test
    void missingOrBrokenCalendarsAndTimeZonesAreCountedNotFatal() throws IOException {
        Map<String, String> files = GtfsZips.small();
        files.remove("calendar.txt");
        files.remove("agency.txt");
        StaticGtfs gtfs = read(files);
        assertTrue(gtfs.calendar().isAssumed());
        assertTrue(gtfs.runsOn("T1", LocalDate.of(2026, 1, 25)));
        assertEquals(Optional.empty(), gtfs.timezone());
        assertEquals(Map.of("no agency.txt, so no time zone", 1,
                "no service calendar, so every trip is assumed to run every day", 1), gtfs.problems());

        files = GtfsZips.small();
        files.put("agency.txt", "agency_name,agency_timezone\nA,Mars/Olympus\nB,Asia/Kolkata\nC,Asia/Dubai\n");
        files.put("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,"
                + "end_date\nWK,1,1,1,1,1,0,0,20260101,20261231\nWK,1,1,1,1,1,1,1,20260101,20261231\n"
                + "BAD,1,1,2,1,1,0,0,20260101,20261231\nLATE,1,1,1,1,1,0,0,20261231,20260101\n");
        files.put("trips.txt", "route_id,service_id,trip_id\nR1,WK,T1\nR1,NOWHERE,T2\n");
        gtfs = read(files);
        assertEquals(Optional.of(ZoneId.of("Asia/Kolkata")), gtfs.timezone());
        assertEquals(Map.of("agency with an unknown time zone", 1, "agencies with different time zones", 1,
                "duplicate calendar service id", 1, "calendar row that cannot be read", 2,
                "trip whose service is not in the calendar", 1), gtfs.problems());
        assertFalse(gtfs.runsOn("T1", LocalDate.of(2026, 1, 25)), "the first WK row wins");
        assertFalse(gtfs.runsOn("T2", LocalDate.of(2026, 1, 27)));
    }
}
