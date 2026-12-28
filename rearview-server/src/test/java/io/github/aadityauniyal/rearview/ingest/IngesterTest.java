package io.github.aadityauniyal.rearview.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.VehicleDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.feed.FeedFormatException;
import io.github.aadityauniyal.rearview.feed.FeedParser;
import io.github.aadityauniyal.rearview.feed.VehiclePing;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.sim.FeedSimulator;
import io.github.aadityauniyal.rearview.sim.SimulationOptions;
import io.github.aadityauniyal.rearview.sim.SyntheticCity;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class IngesterTest {

    private static final long DAY = SimulationOptions.serviceDay(LocalDate.of(2026, 3, 2), ZoneId.of("Asia/Kolkata"));
    private static final StaticGtfs CITY = SyntheticCity.generate(7, 28.61, 77.21, 3, 10, 10, 6, 10);

    /** Counts write calls and passes them on. */
    private static final class Counting implements PingStore {
        final MemoryPingStore inner = new MemoryPingStore();
        final List<Integer> writes = new ArrayList<>();

        @Override
        public void write(List<Ping> pings) {
            writes.add(pings.size());
            inner.write(pings);
        }

        @Override
        public List<Ping> vehicleTrack(int feed, String vehicleId, long from, long to, int limit) {
            return inner.vehicleTrack(feed, vehicleId, from, to, limit);
        }

        @Override
        public List<Ping> routePings(int feed, String routeId, long from, long to, int limit) {
            return inner.routePings(feed, routeId, from, to, limit);
        }

        @Override
        public void sync() {
        }

        @Override
        public void close() {
        }
    }

    private static byte[] feed(long header, VehiclePosition.Builder... vehicles) {
        FeedMessage.Builder message = FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(header));
        int i = 0;
        for (VehiclePosition.Builder vehicle : vehicles) {
            message.addEntity(FeedEntity.newBuilder().setId("e" + i++).setVehicle(vehicle));
        }
        return message.build().toByteArray();
    }

    private static VehiclePosition.Builder at(String id, long time) {
        VehiclePosition.Builder v = VehiclePosition.newBuilder()
                .setVehicle(VehicleDescriptor.newBuilder().setId(id))
                .setPosition(Position.newBuilder().setLatitude(28.6f).setLongitude(77.2f));
        return time > 0 ? v.setTimestamp(time) : v;
    }

    @Test
    void storesEachDistinctReportOnceWithOneWritePerSnapshot() throws IOException {
        Counting store = new Counting();
        Ingester ingester = new Ingester(store, 3);
        FeedSimulator sim = new FeedSimulator(CITY, SimulationOptions.messy(4, DAY));
        Map<String, TreeSet<Long>> expected = new HashMap<>();
        int snapshots = 0;
        for (long t = DAY + 7 * 3600; t < DAY + 8 * 3600; t += 5) {
            byte[] bytes = sim.snapshotAt(t);
            ingester.ingest(Instant.ofEpochSecond(t), bytes);
            snapshots++;
            Map<String, Long> newest = new HashMap<>();
            for (VehiclePing ping : FeedParser.parse(bytes).pings()) {
                newest.putIfAbsent(ping.vehicleId(), ping.timestampSeconds() * 1000);
            }
            newest.forEach((vehicle, millis) -> {
                TreeSet<Long> times = expected.computeIfAbsent(vehicle, k -> new TreeSet<>());
                if (times.isEmpty() || millis > times.last()) {
                    times.add(millis);
                }
            });
        }
        assertEquals(snapshots, store.writes.size());
        long stored = 0;
        for (Map.Entry<String, TreeSet<Long>> e : expected.entrySet()) {
            List<Long> times = store.vehicleTrack(3, e.getKey(), 0, Long.MAX_VALUE, 100_000).stream()
                    .map(Ping::timestampMillis).toList();
            assertEquals(new ArrayList<>(e.getValue()), times, e.getKey());
            stored += times.size();
        }
        assertEquals(stored, store.writes.stream().mapToLong(Integer::longValue).sum());
        assertTrue(stored > 1000, "stored " + stored);
    }

    @Test
    void aRepeatedSnapshotWritesNothingNew() throws IOException {
        Counting store = new Counting();
        Ingester ingester = new Ingester(store, 1);
        byte[] bytes = feed(1000, at("a", 990), at("b", 995));
        assertEquals(new IngestResult(2, 0, 0, 0, 0, 0), ingester.ingest(Instant.ofEpochSecond(1000), bytes));
        assertEquals(new IngestResult(0, 2, 0, 0, 0, 0), ingester.ingest(Instant.ofEpochSecond(1005), bytes));
        assertEquals(List.of(2, 0), store.writes);
        assertEquals(2, ingester.vehiclesTracked());
    }

    @Test
    void anOlderReportIsSkippedAndANewerOneStored() throws IOException {
        Counting store = new Counting();
        Ingester ingester = new Ingester(store, 1);
        ingester.ingest(Instant.ofEpochSecond(1000), feed(1000, at("a", 990)));
        assertEquals(new IngestResult(0, 1, 0, 0, 0, 0),
                ingester.ingest(Instant.ofEpochSecond(1010), feed(1010, at("a", 980))));
        assertEquals(new IngestResult(1, 0, 0, 0, 0, 0),
                ingester.ingest(Instant.ofEpochSecond(1020), feed(1020, at("a", 1015))));
        assertEquals(2, store.vehicleTrack(1, "a", 0, Long.MAX_VALUE, 10).size());
    }

    @Test
    void usesTheHeaderTimeWhenTheVehicleGivesNone() throws IOException {
        Counting store = new Counting();
        Ingester ingester = new Ingester(store, 1);
        IngestResult result = ingester.ingest(Instant.ofEpochSecond(1003), feed(1000, at("a", 0)));
        assertEquals(1, result.written());
        Ping ping = store.vehicleTrack(1, "a", 0, Long.MAX_VALUE, 10).get(0);
        assertEquals(1_000_000, ping.timestampMillis());
        assertTrue(ping.timestampFromHeader());
        assertEquals(1_003_000, ping.receivedAtMillis());

        assertEquals(new IngestResult(0, 0, 0, 1, 0, 0), ingester.ingest(Instant.ofEpochSecond(1010), feed(0, at("b", 0))));
    }

    @Test
    void duplicatesAndFutureTimesAreCountedAndLeftOut() throws IOException {
        Counting store = new Counting();
        Ingester ingester = new Ingester(store, 1);
        IngestResult result = ingester.ingest(Instant.ofEpochSecond(10_000),
                feed(10_000, at("a", 9_990), at("a", 9_990), at("b", 10_000 + 3601), at("c", 10_000 + 3599)));
        assertEquals(new IngestResult(2, 0, 1, 0, 1, 0), result);
    }

    @Test
    void latePingsAreMarkedBeforeAndAfterTheyAreWritten() throws IOException {
        List<String> events = new ArrayList<>();
        MemoryPingStore memory = new MemoryPingStore();
        PingStore store = new PingStore() {
            @Override
            public void write(List<Ping> batch) {
                events.add("write " + batch.size());
                memory.write(batch);
            }

            @Override
            public List<Ping> vehicleTrack(int feed, String vehicleId, long from, long to, int limit) {
                return memory.vehicleTrack(feed, vehicleId, from, to, limit);
            }

            @Override
            public List<Ping> routePings(int feed, String routeId, long from, long to, int limit) {
                return memory.routePings(feed, routeId, from, to, limit);
            }

            @Override
            public void sync() {
            }

            @Override
            public void close() {
            }
        };
        LateHours hours = new LateHours() {
            @Override
            public int beforeWrite(List<Ping> pings) {
                events.add("before " + pings.size());
                return (int) pings.stream().filter(p -> p.timestampMillis() < 1_000_000).count();
            }

            @Override
            public void afterWrite(List<Ping> pings) {
                events.add("after " + pings.size());
            }
        };
        Ingester ingester = new Ingester(store, 1, hours);
        IngestResult result = ingester.ingest(Instant.ofEpochSecond(1100), feed(1100, at("a", 990), at("b", 1090)));
        assertEquals(new IngestResult(2, 0, 0, 0, 0, 1), result);
        ingester.ingest(Instant.ofEpochSecond(1200), feed(1200, at("a", 1190)));
        ingester.ingest(Instant.ofEpochSecond(1300), feed(1300, at("a", 1190)));
        assertEquals(List.of("before 2", "write 2", "after 2", "before 1", "write 1", "write 0"), events,
                "no marks for on-time pings, and none for a snapshot with nothing new");
    }

    @Test
    void aRestartRewritesTheSamePingsAndChangesNothing() throws IOException {
        MemoryPingStore store = new MemoryPingStore();
        byte[] bytes = feed(1000, at("a", 990), at("b", 995));
        new Ingester(store, 1).ingest(Instant.ofEpochSecond(1000), bytes);
        List<Ping> before = store.vehicleTrack(1, "a", 0, Long.MAX_VALUE, 10);
        assertEquals(2, new Ingester(store, 1).ingest(Instant.ofEpochSecond(1000), bytes).written());
        assertEquals(before, store.vehicleTrack(1, "a", 0, Long.MAX_VALUE, 10));
    }

    @Test
    void aFailedWriteIsRetriedByTheNextSnapshot() throws IOException {
        Counting working = new Counting();
        boolean[] fail = {true};
        PingStore flaky = new PingStore() {
            @Override
            public void write(List<Ping> pings) throws IOException {
                if (fail[0]) {
                    throw new IOException("disk full");
                }
                working.write(pings);
            }

            @Override
            public List<Ping> vehicleTrack(int feed, String v, long from, long to, int limit) {
                return working.vehicleTrack(feed, v, from, to, limit);
            }

            @Override
            public List<Ping> routePings(int feed, String r, long from, long to, int limit) {
                return working.routePings(feed, r, from, to, limit);
            }

            @Override
            public void sync() {
            }

            @Override
            public void close() {
            }
        };
        Ingester ingester = new Ingester(flaky, 1);
        byte[] bytes = feed(1000, at("a", 990));
        assertThrows(IOException.class, () -> ingester.ingest(Instant.ofEpochSecond(1000), bytes));
        fail[0] = false;
        assertEquals(1, ingester.ingest(Instant.ofEpochSecond(1005), bytes).written());
    }

    @Test
    void bytesThatAreNotAFeedStoreNothing() {
        Counting store = new Counting();
        assertThrows(FeedFormatException.class,
                () -> new Ingester(store, 1).ingest(Instant.EPOCH, new byte[] {1, 2, 3}));
        assertTrue(store.writes.isEmpty());
    }
}
