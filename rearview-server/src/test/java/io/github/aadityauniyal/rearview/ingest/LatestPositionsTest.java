package io.github.aadityauniyal.rearview.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.MemoryPingStore;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingStore;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class LatestPositionsTest {

    private static final int FEED = 4;
    private static final long T0 = 1_766_000_000_000L;

    private static Ping ping(int feed, String vehicle, long secondsAfterT0) {
        return new Ping(feed, vehicle, T0 + secondsAfterT0 * 1000, 28_610_000, 77_210_000, Ping.NONE, Ping.NONE,
                "R1", "", T0 + secondsAfterT0 * 1000, false);
    }

    private static List<String> vehiclesAt(List<Ping> pings) {
        return pings.stream().map(p -> p.vehicleId() + "@" + (p.timestampMillis() - T0) / 1000).toList();
    }

    @Test
    void keepsEachVehiclesLatestPingInVehicleOrder() {
        LatestPositions board = new LatestPositions(FEED);
        board.add(List.of(ping(FEED, "B", 10), ping(FEED, "A", 10)));
        board.add(List.of(ping(FEED, "B", 20), ping(FEED, "A", 5)));
        assertEquals(List.of("A@10", "B@20"), vehiclesAt(board.since(0)), "an older ping changes nothing");
        assertEquals(List.of("B@20"), vehiclesAt(board.since(T0 + 15_000)));
        assertEquals(List.of("A@10", "B@20"), vehiclesAt(board.since(T0 + 10_000)), "since is inclusive");
    }

    @Test
    void ignoresOtherFeeds() {
        LatestPositions board = new LatestPositions(FEED);
        board.add(List.of(ping(FEED + 1, "A", 10)));
        assertEquals(0, board.size());
    }

    @Test
    void forgetsVehiclesThatHaveBeenQuietForAnHour() {
        LatestPositions board = new LatestPositions(FEED);
        board.add(List.of(ping(FEED, "gone", 0), ping(FEED, "here", 0)));
        board.add(List.of(ping(FEED, "here", 3600)));
        assertEquals(2, board.size(), "exactly an hour is still kept");
        board.add(List.of(ping(FEED, "here", 3601)));
        assertEquals(List.of("here@3601"), vehiclesAt(board.since(0)));
    }

    @Test
    void aWatchedStoreFeedsTheBoardOnlyAfterItsWriteSucceeds() throws IOException {
        LatestPositions board = new LatestPositions(FEED);
        MemoryPingStore memory = new MemoryPingStore();
        PingStore watched = board.watching(memory);
        watched.write(List.of(ping(FEED, "A", 10)));
        assertEquals(1, memory.vehicleTrack(FEED, "A", 0, Long.MAX_VALUE, 10).size());
        assertEquals(1, watched.vehicleTrack(FEED, "A", 0, Long.MAX_VALUE, 10).size());
        assertEquals(1, watched.routePings(FEED, "R1", 0, Long.MAX_VALUE, 10).size());
        assertEquals(List.of("A@10"), vehiclesAt(board.since(0)));

        PingStore failing = board.watching(new PingStore() {
            @Override
            public void write(List<Ping> batch) throws IOException {
                throw new IOException("disk full");
            }

            @Override
            public List<Ping> vehicleTrack(int feed, String vehicleId, long fromMillis, long toMillis, int limit) {
                return List.of();
            }

            @Override
            public List<Ping> routePings(int feed, String routeId, long fromMillis, long toMillis, int limit) {
                return List.of();
            }

            @Override
            public void sync() {
            }

            @Override
            public void close() {
            }
        });
        assertThrows(IOException.class, () -> failing.write(List.of(ping(FEED, "A", 20))));
        assertEquals(List.of("A@10"), vehiclesAt(board.since(0)), "the board does not run ahead of the store");
    }

    @Test
    void refusesAFeedNumberOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> new LatestPositions(-1));
        assertThrows(IllegalArgumentException.class, () -> new LatestPositions(Ping.MAX_FEED + 1));
        assertTrue(new LatestPositions(Ping.MAX_FEED).since(0).isEmpty());
    }
}
