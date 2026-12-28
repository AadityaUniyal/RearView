package io.github.aadityauniyal.rearview.core;

import io.github.aadityauniyal.sediment.Cursor;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.Snapshot;
import io.github.aadityauniyal.sediment.WriteBatch;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Pings in Sediment. Each ping is one entry in the vehicle space, holding the ping, and, if it has a route, one
 * empty entry in the route index that points to it by vehicle and time. Both go in one {@link WriteBatch}, so a
 * crash never leaves one without the other.
 *
 * <p>A route query scans the index and reads each ping it points to, both from one snapshot so a concurrent
 * write cannot slip between them. If a ping was rewritten onto another route, its old index entry is still
 * there; the query sees that the ping's route no longer matches and skips it. Removing the old entry would cost a
 * read on every write, and ingest rarely rewrites a ping.
 */
public final class SedimentPingStore implements PingStore {

    private static final byte[] EMPTY = new byte[0];

    private final Sediment db;

    public SedimentPingStore(Sediment db) {
        this.db = db;
    }

    public static SedimentPingStore open(Path directory, Options options) throws IOException {
        return new SedimentPingStore(Sediment.open(directory, options));
    }

    /** The engine underneath, for its statistics. */
    public Sediment engine() {
        return db;
    }

    @Override
    public void write(List<Ping> pings) throws IOException {
        if (pings.isEmpty()) {
            return;
        }
        WriteBatch batch = new WriteBatch();
        for (Ping ping : pings) {
            batch.put(Keys.vehiclePing(ping.feed(), ping.vehicleId(), ping.timestampMillis()),
                    PingCodec.encodeValue(ping));
            if (ping.hasRoute()) {
                batch.put(Keys.routePing(ping.feed(), ping.routeId(), ping.timestampMillis(), ping.vehicleId()),
                        EMPTY);
            }
        }
        db.write(batch);
    }

    @Override
    public List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis, int limit)
            throws IOException {
        List<Ping> out = new ArrayList<>();
        if (fromMillis >= toMillis || limit <= 0) {
            return out;
        }
        try (Cursor cursor = db.scan(Keys.vehiclePing(feed, vehicleId, fromMillis),
                Keys.vehiclePing(feed, vehicleId, toMillis))) {
            while (out.size() < limit && cursor.next()) {
                Keys.VehicleKey key = Keys.readVehiclePing(cursor.key());
                out.add(PingCodec.decode(feed, vehicleId, key.timeMillis(), cursor.value()));
            }
        }
        return out;
    }

    @Override
    public List<Ping> routePings(int feed, String routeId, long fromMillis, long toMillis, int limit)
            throws IOException {
        List<Ping> out = new ArrayList<>();
        if (routeId.isEmpty() || fromMillis >= toMillis || limit <= 0) {
            return out;
        }
        try (Snapshot snapshot = db.snapshot();
                Cursor cursor = db.scan(Keys.routePingsFrom(feed, routeId, fromMillis),
                        Keys.routePingsFrom(feed, routeId, toMillis), snapshot)) {
            while (out.size() < limit && cursor.next()) {
                Keys.RouteKey entry = Keys.readRoutePing(cursor.key());
                byte[] value = db.get(Keys.vehiclePing(feed, entry.vehicleId(), entry.timeMillis()), snapshot);
                if (value == null) {
                    continue;
                }
                Ping ping = PingCodec.decode(feed, entry.vehicleId(), entry.timeMillis(), value);
                if (ping.routeId().equals(routeId)) {
                    out.add(ping);
                }
            }
        }
        return out;
    }

    @Override
    public void sync() throws IOException {
        db.sync();
    }

    @Override
    public void close() throws IOException {
        db.close();
    }
}
