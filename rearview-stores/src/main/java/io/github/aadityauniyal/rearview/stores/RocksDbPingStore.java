package io.github.aadityauniyal.rearview.stores;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingCodec;
import io.github.aadityauniyal.rearview.core.PingStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.rocksdb.FlushOptions;
import org.rocksdb.Options;
import org.rocksdb.ReadOptions;
import org.rocksdb.RocksDB;
import org.rocksdb.RocksDBException;
import org.rocksdb.RocksIterator;
import org.rocksdb.Snapshot;
import org.rocksdb.WriteBatch;
import org.rocksdb.WriteOptions;

/**
 * Pings in RocksDB, laid out exactly as in {@code SedimentPingStore}: the same keys, the same values, one
 * write batch per snapshot, and route queries that read the index and the pings from one snapshot. Only the
 * engine differs, so a benchmark between the two measures the engines and not the layouts.
 *
 * <p>RocksDB's default comparator orders keys as unsigned bytes, as Sediment does, so the same ranges hold the
 * same pings. Writes go to RocksDB's write-ahead log without an fsync each; {@link #sync()} syncs the log, which
 * matches Sediment when it syncs on request.
 */
public final class RocksDbPingStore implements PingStore {

    static {
        RocksDB.loadLibrary();
    }

    private static final byte[] EMPTY = new byte[0];

    private final Options options;
    private final WriteOptions writeOptions;
    private final RocksDB db;

    private RocksDbPingStore(Options options, RocksDB db) {
        this.options = options;
        this.writeOptions = new WriteOptions();
        this.db = db;
    }

    /** Opens or creates a store in {@code directory}, with RocksDB's default tuning. */
    public static RocksDbPingStore open(Path directory) throws IOException {
        Options options = new Options().setCreateIfMissing(true);
        try {
            return new RocksDbPingStore(options, RocksDB.open(options, directory.toString()));
        } catch (RocksDBException e) {
            options.close();
            throw new IOException("cannot open RocksDB at " + directory, e);
        }
    }

    /** The engine underneath, for its statistics. */
    public RocksDB engine() {
        return db;
    }

    @Override
    public void write(List<Ping> pings) throws IOException {
        if (pings.isEmpty()) {
            return;
        }
        try (WriteBatch batch = new WriteBatch()) {
            for (Ping ping : pings) {
                batch.put(Keys.vehiclePing(ping.feed(), ping.vehicleId(), ping.timestampMillis()),
                        PingCodec.encodeValue(ping));
                if (ping.hasRoute()) {
                    batch.put(Keys.routePing(ping.feed(), ping.routeId(), ping.timestampMillis(), ping.vehicleId()),
                            EMPTY);
                }
            }
            db.write(writeOptions, batch);
        } catch (RocksDBException e) {
            throw new IOException("RocksDB write failed", e);
        }
    }

    @Override
    public List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis, int limit)
            throws IOException {
        List<Ping> out = new ArrayList<>();
        if (fromMillis >= toMillis || limit <= 0) {
            return out;
        }
        byte[] end = Keys.vehiclePing(feed, vehicleId, toMillis);
        try (ReadOptions read = new ReadOptions(); RocksIterator it = db.newIterator(read)) {
            for (it.seek(Keys.vehiclePing(feed, vehicleId, fromMillis));
                    out.size() < limit && it.isValid() && Arrays.compareUnsigned(it.key(), end) < 0; it.next()) {
                Keys.VehicleKey key = Keys.readVehiclePing(it.key());
                out.add(PingCodec.decode(feed, vehicleId, key.timeMillis(), it.value()));
            }
            check(it);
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
        byte[] end = Keys.routePingsFrom(feed, routeId, toMillis);
        Snapshot snapshot = db.getSnapshot();
        try (ReadOptions read = new ReadOptions().setSnapshot(snapshot); RocksIterator it = db.newIterator(read)) {
            for (it.seek(Keys.routePingsFrom(feed, routeId, fromMillis));
                    out.size() < limit && it.isValid() && Arrays.compareUnsigned(it.key(), end) < 0; it.next()) {
                Keys.RouteKey entry = Keys.readRoutePing(it.key());
                byte[] value = db.get(read, Keys.vehiclePing(feed, entry.vehicleId(), entry.timeMillis()));
                if (value == null) {
                    continue;
                }
                Ping ping = PingCodec.decode(feed, entry.vehicleId(), entry.timeMillis(), value);
                if (ping.routeId().equals(routeId)) {
                    out.add(ping);
                }
            }
            check(it);
        } catch (RocksDBException e) {
            throw new IOException("RocksDB read failed", e);
        } finally {
            db.releaseSnapshot(snapshot);
        }
        return out;
    }

    private static void check(RocksIterator it) throws IOException {
        try {
            it.status();
        } catch (RocksDBException e) {
            throw new IOException("RocksDB read failed", e);
        }
    }

    @Override
    public void sync() throws IOException {
        try {
            db.flushWal(true);
        } catch (RocksDBException e) {
            throw new IOException("RocksDB sync failed", e);
        }
    }

    /** Flushes the memtable to a table file, so tests and benchmarks can see files on disk. */
    public void flush() throws IOException {
        try (FlushOptions flush = new FlushOptions().setWaitForFlush(true)) {
            db.flush(flush);
        } catch (RocksDBException e) {
            throw new IOException("RocksDB flush failed", e);
        }
    }

    @Override
    public void close() throws IOException {
        try {
            db.syncWal();
        } catch (RocksDBException e) {
            throw new IOException("RocksDB sync failed", e);
        } finally {
            db.close();
            writeOptions.close();
            options.close();
        }
    }
}
