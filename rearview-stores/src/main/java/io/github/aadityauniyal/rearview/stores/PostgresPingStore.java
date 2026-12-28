package io.github.aadityauniyal.rearview.stores;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Pings in a Postgres table, the way most teams would store them: one row per ping, keyed by feed, vehicle and
 * time, and a partial index on route and time for route queries. The table and index are created in the
 * connection's current schema if they are missing.
 *
 * <p>Ids are stored with the {@code "C"} collation, so they sort by their bytes as in the key-value stores. A
 * snapshot is one transaction, and a rewritten ping is an upsert, so its route moves with it and a route query
 * needs no extra check. Commits are durable when Postgres runs with its default {@code synchronous_commit}, so
 * {@link #sync()} has nothing to do.
 *
 * <p>Postgres text cannot hold a NUL character, which the key-value stores accept; a snapshot with one fails as
 * a whole and is rolled back. One store holds one connection, so its methods take turns.
 */
public final class PostgresPingStore implements PingStore {

    private static final String SCHEMA = """
            CREATE TABLE IF NOT EXISTS pings (
                feed integer NOT NULL,
                vehicle_id text COLLATE "C" NOT NULL,
                ts bigint NOT NULL,
                latitude_e6 integer NOT NULL,
                longitude_e6 integer NOT NULL,
                bearing_cd integer NOT NULL,
                speed_cm_s integer NOT NULL,
                route_id text COLLATE "C" NOT NULL,
                trip_id text COLLATE "C" NOT NULL,
                received_at bigint NOT NULL,
                ts_from_header boolean NOT NULL,
                PRIMARY KEY (feed, vehicle_id, ts)
            );
            CREATE INDEX IF NOT EXISTS pings_by_route ON pings (feed, route_id, ts) WHERE route_id <> ''
            """;

    private static final String UPSERT = """
            INSERT INTO pings (feed, vehicle_id, ts, latitude_e6, longitude_e6, bearing_cd, speed_cm_s, route_id,
                               trip_id, received_at, ts_from_header)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (feed, vehicle_id, ts) DO UPDATE SET
                latitude_e6 = EXCLUDED.latitude_e6, longitude_e6 = EXCLUDED.longitude_e6,
                bearing_cd = EXCLUDED.bearing_cd, speed_cm_s = EXCLUDED.speed_cm_s, route_id = EXCLUDED.route_id,
                trip_id = EXCLUDED.trip_id, received_at = EXCLUDED.received_at,
                ts_from_header = EXCLUDED.ts_from_header
            """;

    private static final String COLUMNS = "feed, vehicle_id, ts, latitude_e6, longitude_e6, bearing_cd, speed_cm_s, "
            + "route_id, trip_id, received_at, ts_from_header";

    private static final String TRACK = "SELECT " + COLUMNS + " FROM pings"
            + " WHERE feed = ? AND vehicle_id = ? AND ts >= ? AND ts < ? ORDER BY ts LIMIT ?";

    private static final String ROUTE = "SELECT " + COLUMNS + " FROM pings"
            + " WHERE feed = ? AND route_id = ? AND route_id <> '' AND ts >= ? AND ts < ?"
            + " ORDER BY ts, vehicle_id LIMIT ?";

    private final Connection connection;

    /** Takes over {@code connection}, creating the table if needed; closing the store closes it. */
    public PostgresPingStore(Connection connection) throws IOException {
        this.connection = connection;
        try {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(SCHEMA);
            }
            connection.commit();
        } catch (SQLException e) {
            throw failed("cannot create the pings table", e);
        }
    }

    /** Connects to a JDBC URL such as {@code jdbc:postgresql://localhost:5432/rearview?user=rearview}. */
    public static PostgresPingStore open(String jdbcUrl) throws IOException {
        try {
            return new PostgresPingStore(DriverManager.getConnection(jdbcUrl));
        } catch (SQLException e) {
            throw failed("cannot connect to Postgres", e);
        }
    }

    @Override
    public synchronized void write(List<Ping> pings) throws IOException {
        if (pings.isEmpty()) {
            return;
        }
        try (PreparedStatement upsert = connection.prepareStatement(UPSERT)) {
            for (Ping ping : pings) {
                upsert.setInt(1, ping.feed());
                upsert.setString(2, ping.vehicleId());
                upsert.setLong(3, ping.timestampMillis());
                upsert.setInt(4, ping.latitudeE6());
                upsert.setInt(5, ping.longitudeE6());
                upsert.setInt(6, ping.bearingCentidegrees());
                upsert.setInt(7, ping.speedCmPerSecond());
                upsert.setString(8, ping.routeId());
                upsert.setString(9, ping.tripId());
                upsert.setLong(10, ping.receivedAtMillis());
                upsert.setBoolean(11, ping.timestampFromHeader());
                upsert.addBatch();
            }
            upsert.executeBatch();
            connection.commit();
        } catch (SQLException e) {
            rollback(e);
            throw failed("Postgres write failed", e);
        }
    }

    @Override
    public synchronized List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis,
            int limit) throws IOException {
        if (fromMillis >= toMillis || limit <= 0) {
            return new ArrayList<>();
        }
        return query(TRACK, feed, vehicleId, fromMillis, toMillis, limit);
    }

    @Override
    public synchronized List<Ping> routePings(int feed, String routeId, long fromMillis, long toMillis, int limit)
            throws IOException {
        if (routeId.isEmpty() || fromMillis >= toMillis || limit <= 0) {
            return new ArrayList<>();
        }
        return query(ROUTE, feed, routeId, fromMillis, toMillis, limit);
    }

    private List<Ping> query(String sql, int feed, String id, long fromMillis, long toMillis, int limit)
            throws IOException {
        List<Ping> out = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(sql)) {
            select.setInt(1, feed);
            select.setString(2, id);
            select.setLong(3, fromMillis);
            select.setLong(4, toMillis);
            select.setInt(5, limit);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    out.add(new Ping(rows.getInt(1), rows.getString(2), rows.getLong(3), rows.getInt(4),
                            rows.getInt(5), rows.getInt(6), rows.getInt(7), rows.getString(8), rows.getString(9),
                            rows.getLong(10), rows.getBoolean(11)));
                }
            }
            connection.commit();
        } catch (SQLException e) {
            rollback(e);
            throw failed("Postgres read failed", e);
        }
        return out;
    }

    private void rollback(SQLException cause) {
        try {
            connection.rollback();
        } catch (SQLException e) {
            cause.addSuppressed(e);
        }
    }

    private static IOException failed(String what, SQLException e) {
        return new IOException(what + ": " + e.getSQLState(), e);
    }

    /** Commits are already durable; see the class comment. */
    @Override
    public void sync() {
    }

    @Override
    public synchronized void close() throws IOException {
        try {
            connection.close();
        } catch (SQLException e) {
            throw failed("cannot close the Postgres connection", e);
        }
    }
}
