package io.github.aadityauniyal.rearview.admin;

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
import io.github.aadityauniyal.rearview.feed.Secret;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FeedTesterTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private final MutableClock clock = new MutableClock(NOW);

    static byte[] snapshot(long headerSeconds, int withTrip, int withoutTrip, int withoutPosition) {
        FeedMessage.Builder message = FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(headerSeconds));
        int n = 0;
        for (int i = 0; i < withTrip + withoutTrip + withoutPosition; i++) {
            VehiclePosition.Builder vehicle = VehiclePosition.newBuilder()
                    .setVehicle(VehicleDescriptor.newBuilder().setId("DL" + i));
            if (i < withTrip + withoutTrip) {
                vehicle.setPosition(Position.newBuilder().setLatitude(28.6f).setLongitude(77.2f));
            }
            if (i < withTrip) {
                vehicle.setTrip(TripDescriptor.newBuilder().setTripId("T" + i));
            }
            message.addEntity(FeedEntity.newBuilder().setId("e" + n++).setVehicle(vehicle));
        }
        return message.build().toByteArray();
    }

    private FeedTester answering(byte[] bytes) {
        return new FeedTester((feed, key) -> bytes, clock);
    }

    @Test
    void aWorkingFeedIsReportedWithWhatDeservesALook() {
        byte[] bytes = snapshot(NOW.getEpochSecond() - 20, 3, 1, 1);
        FeedTester.Report report = answering(bytes).test(FeedRegistryTest.open("delhi-buses"), Optional.empty());

        assertTrue(report.ok(), report.message());
        assertEquals("4 vehicles reported", report.message());
        assertEquals(4, report.vehicles());
        assertEquals(3, report.withTrip());
        assertEquals(bytes.length, report.bytes());
        assertEquals(Optional.of(20L), report.ageSeconds());
        assertEquals(2, report.warnings().size(), report.warnings().toString());
        assertTrue(report.warnings().get(0).startsWith("1 vehicle(s) were left out: 1 without a position"));
        assertTrue(report.warnings().get(1).startsWith("1 of 4 vehicles name no trip"));
    }

    @Test
    void anOldSnapshotIsWarnedAbout() {
        FeedTester.Report report = answering(snapshot(NOW.getEpochSecond() - 3600, 2, 0, 0))
                .test(FeedRegistryTest.open("delhi-buses"), Optional.empty());
        assertTrue(report.ok());
        assertEquals("the snapshot is 60 minutes old; the feed may have stopped updating", report.warnings().get(0));
    }

    @Test
    void aFeedWithNoVehiclesOrNotGtfsRealtimeFails() {
        FeedTester.Report empty = answering(snapshot(NOW.getEpochSecond(), 0, 0, 0))
                .test(FeedRegistryTest.open("delhi-buses"), Optional.empty());
        assertFalse(empty.ok());
        assertEquals("the feed answered, but with no vehicle positions", empty.message());

        FeedTester.Report html = answering("<html>sign in</html>".getBytes(StandardCharsets.UTF_8))
                .test(FeedRegistryTest.open("delhi-buses"), Optional.empty());
        assertFalse(html.ok());
        assertTrue(html.message().startsWith("the response is not GTFS-Realtime"), html.message());
    }

    @Test
    void aFailedFetchIsReportedAndAMissingKeyIsNotSent() {
        FeedTester failing = new FeedTester((feed, key) -> {
            throw new IOException("fetching delhi-buses failed: HTTP 403");
        }, clock);
        FeedTester.Report forbidden = failing.test(
                FeedRegistryTest.keyed("delhi-buses", "https://example.org/vp.pb"), Optional.of(Secret.of("k")));
        assertFalse(forbidden.ok());
        assertEquals("fetching delhi-buses failed: HTTP 403", forbidden.message());

        FeedTester.Report noKey = failing.test(FeedRegistryTest.keyed("delhi-buses", "https://example.org/vp.pb"),
                Optional.empty());
        assertEquals("this feed needs a key to test it", noKey.message());
    }
}
