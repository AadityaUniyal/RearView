package io.github.aadityauniyal.rearview.feed;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader.Incrementality;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns the bytes of a GTFS-Realtime feed into {@link VehiclePing}s.
 *
 * <p>Only vehicle positions are read; trip updates and alerts in the same message are counted as entities and
 * otherwise ignored. A ping is kept only if it has a usable position and some way to name the vehicle. Rather
 * than failing on the first bad entity, the parser counts what it dropped, so the feed health report can show
 * how much of a feed is usable.
 */
public final class FeedParser {

    private FeedParser() {
    }

    public static FeedSnapshot parse(byte[] bytes) throws FeedFormatException {
        FeedMessage message;
        try {
            message = FeedMessage.parseFrom(bytes);
        } catch (InvalidProtocolBufferException e) {
            throw new FeedFormatException("not a GTFS-Realtime message (" + bytes.length + " bytes)", e);
        }
        List<VehiclePing> pings = new ArrayList<>();
        int withoutPosition = 0;
        int badPosition = 0;
        int withoutVehicleId = 0;
        for (FeedEntity entity : message.getEntityList()) {
            if (!entity.hasVehicle() || entity.getIsDeleted()) {
                continue;
            }
            VehiclePosition vehicle = entity.getVehicle();
            if (!vehicle.hasPosition()) {
                withoutPosition++;
                continue;
            }
            Position position = vehicle.getPosition();
            double latitude = position.getLatitude();
            double longitude = position.getLongitude();
            if (!validPosition(latitude, longitude)) {
                badPosition++;
                continue;
            }
            String vehicleId = vehicleId(vehicle);
            if (vehicleId.isEmpty()) {
                withoutVehicleId++;
                continue;
            }
            pings.add(new VehiclePing(
                    vehicleId,
                    vehicle.hasTrip() ? vehicle.getTrip().getTripId() : "",
                    vehicle.hasTrip() ? vehicle.getTrip().getRouteId() : "",
                    latitude,
                    longitude,
                    position.hasBearing() ? position.getBearing() : Float.NaN,
                    position.hasSpeed() ? position.getSpeed() : Float.NaN,
                    vehicle.getTimestamp()));
        }
        return new FeedSnapshot(
                message.getHeader().getTimestamp(),
                message.getHeader().getIncrementality() == Incrementality.DIFFERENTIAL,
                message.getEntityCount(),
                pings,
                withoutPosition,
                badPosition,
                withoutVehicleId);
    }

    private static boolean validPosition(double latitude, double longitude) {
        if (Double.isNaN(latitude) || Double.isNaN(longitude)) {
            return false;
        }
        if (latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            return false;
        }
        // 0, 0 is in the Gulf of Guinea: in a city's bus feed it means a GPS unit with no fix.
        return latitude != 0 || longitude != 0;
    }

    /**
     * The vehicle's id, or its label if it has no id. The entity id is not used: the spec only requires it to be
     * unique within one message, so it need not name the same vehicle from one snapshot to the next.
     */
    private static String vehicleId(VehiclePosition vehicle) {
        if (!vehicle.hasVehicle()) {
            return "";
        }
        if (!vehicle.getVehicle().getId().isBlank()) {
            return vehicle.getVehicle().getId();
        }
        return vehicle.getVehicle().getLabel().isBlank() ? "" : vehicle.getVehicle().getLabel();
    }
}
