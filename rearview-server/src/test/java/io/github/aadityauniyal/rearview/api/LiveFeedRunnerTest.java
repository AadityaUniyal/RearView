package io.github.aadityauniyal.rearview.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehicleDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import io.github.aadityauniyal.rearview.admin.FeedRunner;
import io.github.aadityauniyal.rearview.admin.FeedSettings;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.MemoryReliabilityStore;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfsLoader;
import io.github.aadityauniyal.rearview.health.HealthWindow;
import io.github.aadityauniyal.rearview.poll.FeedSource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Also gives other tests a publisher's timetable and positions. */
public class LiveFeedRunnerTest {

    private final Cities cities = new Cities();
    private final MemoryPingStore pings = new MemoryPingStore();
    private final MemoryReliabilityStore reliability = new MemoryReliabilityStore();
    private final AtomicInteger timetableFailures = new AtomicInteger();
    private final AtomicInteger liveFetches = new AtomicInteger();
    private volatile boolean liveDown;
    private LiveFeedRunner runner;

    public static byte[] timetableZip() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("agency.txt", "agency_name,agency_url,agency_timezone\nTest buses,https://example.org,Asia/Kolkata\n");
        files.put("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,"
                + "end_date\nWK,1,1,1,1,1,1,1,20260101,20271231\n");
        files.put("routes.txt", "route_id,route_short_name,route_long_name,route_type\nR1,534,Anand Vihar,3\n");
        files.put("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\nS1,First,28.60,77.20\nS2,Second,28.61,77.21\n");
        files.put("trips.txt", "route_id,service_id,trip_id,direction_id\nR1,WK,T1,0\n");
        files.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1,08:00:00,08:00:30,S1,1\nT1,08:05:00,08:05:00,S2,2\n");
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

    public static byte[] positions(Instant at) {
        return FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(at.getEpochSecond()))
                .addEntity(FeedEntity.newBuilder().setId("e1").setVehicle(VehiclePosition.newBuilder()
                        .setVehicle(VehicleDescriptor.newBuilder().setId("DL1PC0001"))
                        .setTrip(TripDescriptor.newBuilder().setTripId("T1").setRouteId("R1"))
                        .setPosition(Position.newBuilder().setLatitude(28.6f).setLongitude(77.2f))
                        .setTimestamp(at.getEpochSecond())))
                .build().toByteArray();
    }

    private LiveFeedRunner runner(int timetableFailuresFirst) {
        timetableFailures.set(timetableFailuresFirst);
        LiveFeedRunner.Sources sources = new LiveFeedRunner.Sources() {
            @Override
            public FeedSource live(Feed feed, Optional<Secret> key) {
                return () -> {
                    liveFetches.incrementAndGet();
                    if (liveDown) {
                        throw new IOException("fetching " + feed.id() + " failed: HTTP 503");
                    }
                    return positions(Instant.now());
                };
            }

            @Override
            public StaticGtfsLoader.Fetcher timetable(Feed feed) {
                return (etag, lastModified) -> timetableFailures.getAndDecrement() > 0
                        ? new StaticGtfsLoader.Response(500, new byte[0], Optional.empty(), Optional.empty())
                        : new StaticGtfsLoader.Response(200, timetableZip(), Optional.empty(), Optional.empty());
            }
        };
        runner = new LiveFeedRunner(cities, pings, reliability, Clock.systemUTC(), sources, 2,
                Duration.ofMillis(100), Duration.ofMillis(50));
        return runner;
    }

    @AfterEach
    void close() {
        if (runner != null) {
            runner.close();
        }
    }

    static FeedSettings settings(String id, String slug, int number) {
        Feed feed = new Feed(id, "Delhi", "Delhi buses", URI.create("https://example.org/gtfs.zip"),
                URI.create("https://example.org/vp.pb"), KeyPlacement.NONE, "", Duration.ofSeconds(10), "",
                FeedStatus.ACTIVE);
        Instant now = Instant.now();
        return new FeedSettings(feed, number, slug, now, now);
    }

    private static void waitFor(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(10);
        }
    }

    @Test
    void aStartedFeedServesItsCityAndStoresItsPingsUntilStopped() throws Exception {
        LiveFeedRunner live = runner(0);
        live.start(settings("delhi-buses", "delhi", 7), Optional.empty());

        waitFor("the city", () -> cities.find("delhi").isPresent());
        City city = cities.find("delhi").orElseThrow();
        assertEquals(7, city.feed());
        assertEquals("Delhi", city.name());
        assertEquals(new City.Credit("Delhi buses", ""), city.credit());
        assertEquals(1, city.timetable().get().trips().size());
        waitFor("a stored ping", () -> city.live().size() == 1);
        long now = Instant.now().toEpochMilli();
        assertEquals(1, pings.vehicleTrack(7, "DL1PC0001", now - 60_000, now + 60_000, 10).size());
        waitFor("the polling state", () -> live.state("delhi-buses").detail().startsWith("last snapshot"));
        assertEquals("polling", live.state("delhi-buses").state());

        live.stop("delhi-buses");
        assertTrue(cities.find("delhi").isEmpty());
        assertEquals(new FeedRunner.RunState("stopped", ""), live.state("delhi-buses"));
    }

    @Test
    void aServedFeedNotesEachSnapshotAndSummarizesItsHours() throws Exception {
        LiveFeedRunner live = runner(0);
        live.start(settings("delhi-buses", "delhi", 7), Optional.empty());

        waitFor("a noted snapshot", () -> reliability.lastSnapshot(7).isPresent());
        // A feed polled for the first time finishes its first whole hour, so none is done yet.
        waitFor("the summarizer's note", () -> live.state("delhi-buses").detail().endsWith("no hour finished yet"));
        assertTrue(reliability.watermark(7).isEmpty());
    }

    @Test
    void aPolledFeedsHealthIsMeasuredFromItsSnapshotsUntilItIsStopped() throws Exception {
        LiveFeedRunner live = runner(0);
        assertTrue(live.health("delhi-buses").isEmpty());
        live.start(settings("delhi-buses", "delhi", 7), Optional.empty());

        waitFor("a measured snapshot", () -> !live.health("delhi-buses").isEmpty()
                && live.health("delhi-buses").get(0).health().snapshots() > 0);
        HealthWindow.Period today = live.health("delhi-buses").get(0);
        assertFalse(today.complete());
        assertEquals(1, today.health().vehiclesMax());
        assertEquals(1.0, today.health().tripShare());
        // Matched against the feed's own timetable.
        assertEquals(1, today.health().liveTripsInStaticGtfs());

        live.stop("delhi-buses");
        assertTrue(live.health("delhi-buses").isEmpty());
    }

    @Test
    void aTimetableThatFailsIsTriedAgainAndTheCityWaitsForIt() throws Exception {
        LiveFeedRunner live = runner(1);
        live.start(settings("delhi-buses", "delhi", 7), Optional.empty());

        waitFor("the failure", () -> live.state("delhi-buses").state().equals("failing"));
        assertTrue(live.state("delhi-buses").detail().contains("HTTP 500"), live.state("delhi-buses").detail());
        assertTrue(cities.find("delhi").isEmpty());
        assertEquals(0, liveFetches.get(), "no polling before the timetable loads");

        waitFor("the city after the retry", () -> cities.find("delhi").isPresent());
        waitFor("polling", () -> liveFetches.get() > 0);
    }

    @Test
    void aFailingLiveFeedIsReportedAndAStoppedOneIsNotPolledAgain() throws Exception {
        liveDown = true;
        LiveFeedRunner live = runner(0);
        live.start(settings("delhi-buses", "delhi", 7), Optional.empty());

        waitFor("the failure", () -> live.state("delhi-buses").state().equals("failing"));
        assertEquals("fetching delhi-buses failed: HTTP 503", live.state("delhi-buses").detail());

        live.stop("delhi-buses");
        int fetches = liveFetches.get();
        Thread.sleep(200);
        assertEquals(fetches, liveFetches.get());
    }

    @Test
    void restartingAFeedWithANewShortNameMovesItsCity() throws Exception {
        LiveFeedRunner live = runner(0);
        live.start(settings("delhi-buses", "delhi", 7), Optional.empty());
        waitFor("the city", () -> cities.find("delhi").isPresent());

        live.start(settings("delhi-buses", "new-delhi", 7), Optional.empty());
        waitFor("the moved city", () -> cities.find("new-delhi").isPresent());
        assertTrue(cities.find("delhi").isEmpty());
        assertEquals(1, cities.all().size());
    }
}
