package io.github.aadityauniyal.rearview.stores;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.PingStoreContract;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Runs only where {@code REARVIEW_TEST_POSTGRES_URL} names a Postgres to test against, such as the service
 * container in CI. Each test gets its own schema, dropped afterwards.
 */
@EnabledIfEnvironmentVariable(named = PostgresPingStoreTest.URL, matches = ".+")
class PostgresPingStoreTest extends PingStoreContract {

    static final String URL = "REARVIEW_TEST_POSTGRES_URL";

    private String schema;

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(System.getenv(URL));
    }

    @BeforeEach
    void createSchema() throws SQLException {
        schema = "rv_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
    }

    @AfterEach
    void dropSchema() throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Override
    protected PingStore open() throws IOException {
        try {
            Connection connection = connect();
            connection.setSchema(schema);
            return new PostgresPingStore(connection);
        } catch (SQLException e) {
            throw new IOException(e);
        }
    }

    @Test
    void aFailedSnapshotLeavesNothingBehind() throws IOException {
        try (PingStore store = open()) {
            Ping good = ping(1, "a", 1000, "R");
            Ping withNulByte = new Ping(1, "b", 1000, 0, 0, Ping.NONE, Ping.NONE, "R", "t\u0000", 0, false);
            assertThrows(IOException.class, () -> store.write(List.of(good, withNulByte)));
            assertEquals(List.of(), store.vehicleTrack(1, "a", 0, 9000, 100));
            store.write(List.of(good));
            assertEquals(List.of(good), store.routePings(1, "R", 0, 9000, 100));
        }
    }
}
