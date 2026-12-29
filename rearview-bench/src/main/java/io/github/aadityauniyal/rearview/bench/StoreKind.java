package io.github.aadityauniyal.rearview.bench;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.SedimentPingStore;
import io.github.aadityauniyal.rearview.stores.PostgresPingStore;
import io.github.aadityauniyal.rearview.stores.RocksDbPingStore;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.SyncMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The stores a benchmark can run on, each opened empty and as durable as the others: a write is in the store's
 * log when it returns but not forced to disk, and a crash can lose the last moments of writes, never part of one.
 * That is how RearView runs Sediment; RocksDB's default writes work the same way, and Postgres is told so with
 * {@code synchronous_commit = off}.
 */
public enum StoreKind {

    SEDIMENT, ROCKSDB, POSTGRES,
    /** The reference store the tests use; not a database. */
    MEMORY;

    /** The environment variable that holds the Postgres JDBC URL; a password never goes in it. */
    public static final String POSTGRES_URL = "REARVIEW_BENCH_POSTGRES_URL";

    /** The only schema the benchmark touches in Postgres. Its pings table is dropped before each run. */
    public static final String POSTGRES_SCHEMA = "rearview_bench";

    public static StoreKind parse(String name) {
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("--store is sediment, rocksdb or postgres");
        }
    }

    /** A store opened empty, and how to measure the room it takes. */
    public interface Opened {
        PingStore store();

        /** Bytes the store uses on disk now; -1 where it has no disk. */
        long diskBytes() throws IOException;
    }

    /**
     * Opens the store empty: in {@code directory}, which must not exist or be empty, for the engines on disk; in
     * the {@value #POSTGRES_SCHEMA} schema of the database {@value #POSTGRES_URL} names, for Postgres.
     */
    public Opened open(Path directory, Map<String, String> environment) throws IOException {
        return open(directory, environment, -1);
    }

    /**
     * As {@link #open(Path, Map)}, with Sediment's block cache set to {@code sedimentBlockCacheBytes}, or left at
     * its default when that is negative. The other stores ignore it.
     */
    public Opened open(Path directory, Map<String, String> environment, long sedimentBlockCacheBytes)
            throws IOException {
        switch (this) {
            case SEDIMENT -> {
                emptyDirectory(directory);
                Options options = Options.defaults().withSyncMode(SyncMode.NONE);
                SedimentPingStore store = SedimentPingStore.open(directory, sedimentBlockCacheBytes < 0 ? options
                        : options.withBlockCacheBytes(sedimentBlockCacheBytes));
                return opened(store, () -> Workload.size(directory));
            }
            case ROCKSDB -> {
                emptyDirectory(directory);
                RocksDbPingStore store = RocksDbPingStore.open(directory);
                return opened(store, () -> Workload.size(directory));
            }
            case POSTGRES -> {
                return postgres(environment.get(POSTGRES_URL));
            }
            case MEMORY -> {
                return opened(new MemoryPingStore(), () -> -1);
            }
            default -> throw new AssertionError(this);
        }
    }

    private interface Size {
        long bytes() throws IOException;
    }

    private static Opened opened(PingStore store, Size size) {
        return new Opened() {
            @Override
            public PingStore store() {
                return store;
            }

            @Override
            public long diskBytes() throws IOException {
                return size.bytes();
            }
        };
    }

    private static void emptyDirectory(Path directory) throws IOException {
        if (directory == null) {
            throw new IllegalArgumentException("--dir is needed for a store on disk");
        }
        if (Files.exists(directory)) {
            try (Stream<Path> entries = Files.list(directory)) {
                if (entries.findAny().isPresent()) {
                    throw new IllegalArgumentException(directory + " is not empty; give a new --dir for each run");
                }
            }
        }
        Files.createDirectories(directory);
    }

    private static Opened postgres(String url) throws IOException {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("set " + POSTGRES_URL + " to a JDBC URL such as "
                    + "jdbc:postgresql://localhost:5432/postgres?user=postgres");
        }
        if (url.toLowerCase(Locale.ROOT).contains("password")) {
            throw new IllegalArgumentException(POSTGRES_URL + " must not hold a password; use trust auth on a "
                    + "local test server or a password file");
        }
        Connection connection;
        try {
            connection = DriverManager.getConnection(url);
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA IF NOT EXISTS " + POSTGRES_SCHEMA);
                statement.execute("DROP TABLE IF EXISTS " + POSTGRES_SCHEMA + ".pings");
                statement.execute("SET search_path TO " + POSTGRES_SCHEMA);
                statement.execute("SET synchronous_commit TO off");
            }
        } catch (SQLException e) {
            // The driver's message can name the URL; only its state is passed on.
            throw new IOException("cannot prepare Postgres for the benchmark (SQL state " + e.getSQLState() + ")");
        }
        PostgresPingStore store = new PostgresPingStore(connection);
        return opened(store, () -> {
            try (Statement statement = connection.createStatement();
                    ResultSet size = statement.executeQuery("SELECT pg_total_relation_size('pings')")) {
                size.next();
                return size.getLong(1);
            } catch (SQLException e) {
                throw new IOException("cannot read the table's size (SQL state " + e.getSQLState() + ")");
            }
        });
    }
}
