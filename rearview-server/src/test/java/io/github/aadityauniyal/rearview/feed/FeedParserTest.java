package io.github.aadityauniyal.rearview.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedHeader.Incrementality;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.TripUpdate;
import com.google.transit.realtime.GtfsRealtime.VehicleDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class FeedParserTest {

    private static FeedMessage.Builder message(long timestamp) {
        return FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(timestamp));
    }

    private static FeedEntity vehicle(String entityId, VehiclePosition.Builder position) {
        return FeedEntity.newBuilder().setId(entityId).setVehicle(position).build();
    }

    private static VehiclePosition.Builder at(String vehicleId, float lat, float lon) {
        return VehiclePosition.newBuilder()
                .setVehicle(VehicleDescriptor.newBuilder().setId(vehicleId))
                .setPosition(Position.newBuilder().setLatitude(lat).setLongitude(lon));
    }

    @Test
    void readsAFullVehiclePosition() throws FeedFormatException {
        VehiclePosition.Builder full = at("DL1PC0001", 28.6139f, 77.2090f)
                .setTrip(TripDescriptor.newBuilder().setTripId("T1").setRouteId("534"))
                .setPosition(Position.newBuilder().setLatitude(28.6139f).setLongitude(77.2090f)
                        .setBearing(90f).setSpeed(8.5f))
                .setTimestamp(1_800_000_000L);
        FeedSnapshot snapshot = FeedParser.parse(message(1_800_000_005L).addEntity(vehicle("e1", full))
                .build().toByteArray());

        assertEquals(1_800_000_005L, snapshot.headerTimestampSeconds());
        assertFalse(snapshot.differential());
        assertEquals(1, snapshot.pings().size());
        VehiclePing ping = snapshot.pings().get(0);
        assertEquals("DL1PC0001", ping.vehicleId());
        assertEquals("T1", ping.tripId());
        assertEquals("534", ping.routeId());
        assertEquals(28.6139, ping.latitude(), 1e-5);
        assertEquals(77.2090, ping.longitude(), 1e-5);
        assertEquals(90f, ping.bearing());
        assertEquals(8.5f, ping.speed());
        assertEquals(1_800_000_000L, ping.timestampSeconds());
        assertTrue(ping.hasTrip());
        assertTrue(ping.hasTimestamp());
    }

    @Test
    void missingOptionalFieldsBecomeEmptyNanOrZero() throws FeedFormatException {
        FeedSnapshot snapshot = FeedParser.parse(message(0).addEntity(vehicle("e1", at("v", 28.5f, 77.1f)))
                .build().toByteArray());
        VehiclePing ping = snapshot.pings().get(0);
        assertEquals("", ping.tripId());
        assertEquals("", ping.routeId());
        assertTrue(Float.isNaN(ping.bearing()));
        assertTrue(Float.isNaN(ping.speed()));
        assertFalse(ping.hasTrip());
        assertFalse(ping.hasTimestamp());
        assertEquals(0, snapshot.headerTimestampSeconds());
    }

    @Test
    void usesTheLabelWhenThereIsNoVehicleIdButNeverTheEntityId() throws FeedFormatException {
        VehiclePosition.Builder labelled = VehiclePosition.newBuilder()
                .setVehicle(VehicleDescriptor.newBuilder().setLabel("Bus 12"))
                .setPosition(Position.newBuilder().setLatitude(28.5f).setLongitude(77.1f));
        VehiclePosition.Builder anonymous = VehiclePosition.newBuilder()
                .setPosition(Position.newBuilder().setLatitude(28.5f).setLongitude(77.1f));
        FeedSnapshot snapshot = FeedParser.parse(message(1).addEntity(vehicle("e1", labelled))
                .addEntity(vehicle("e2", anonymous)).build().toByteArray());
        assertEquals(1, snapshot.pings().size());
        assertEquals("Bus 12", snapshot.pings().get(0).vehicleId());
        assertEquals(1, snapshot.withoutVehicleId());
    }

    @Test
    void countsWhatItDrops() throws FeedFormatException {
        FeedMessage feed = message(1)
                .addEntity(vehicle("ok", at("a", 28.5f, 77.1f)))
                .addEntity(vehicle("nofix", at("b", 0f, 0f)))
                .addEntity(vehicle("range", at("c", 95f, 77.1f)))
                .addEntity(vehicle("nan", at("d", Float.NaN, 77.1f)))
                .addEntity(vehicle("nopos", VehiclePosition.newBuilder()
                        .setVehicle(VehicleDescriptor.newBuilder().setId("e"))))
                .addEntity(FeedEntity.newBuilder().setId("update")
                        .setTripUpdate(TripUpdate.newBuilder().setTrip(TripDescriptor.newBuilder().setTripId("T"))))
                .addEntity(FeedEntity.newBuilder().setId("gone").setIsDeleted(true)
                        .setVehicle(at("f", 28.5f, 77.1f)))
                .build();
        FeedSnapshot snapshot = FeedParser.parse(feed.toByteArray());
        assertEquals(7, snapshot.entities());
        assertEquals(1, snapshot.pings().size());
        assertEquals(3, snapshot.badPosition());
        assertEquals(1, snapshot.withoutPosition());
        assertEquals(0, snapshot.withoutVehicleId());
    }

    @Test
    void flagsDifferentialFeeds() throws FeedFormatException {
        FeedMessage feed = FeedMessage.newBuilder().setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0")
                .setIncrementality(Incrementality.DIFFERENTIAL)).build();
        assertTrue(FeedParser.parse(feed.toByteArray()).differential());
    }

    @Test
    void anEmptyFeedHasNoPings() throws FeedFormatException {
        FeedSnapshot snapshot = FeedParser.parse(message(5).build().toByteArray());
        assertEquals(0, snapshot.entities());
        assertTrue(snapshot.pings().isEmpty());
    }

    @Test
    void rejectsBytesThatAreNotAFeed() {
        byte[] html = "<html><body>Invalid API key</body></html>".getBytes(StandardCharsets.UTF_8);
        FeedFormatException e = assertThrows(FeedFormatException.class, () -> FeedParser.parse(html));
        assertTrue(e.getMessage().contains(html.length + " bytes"));
        assertThrows(FeedFormatException.class, () -> FeedParser.parse(new byte[] {(byte) 0xff, 0x01, 0x02}));
    }
}
