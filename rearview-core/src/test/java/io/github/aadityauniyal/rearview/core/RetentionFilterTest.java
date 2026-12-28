package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.Sediment;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RetentionFilterTest {

    private static final Instant NOW = Instant.parse("2026-03-10T00:00:00Z");
    private static final long DAY = Duration.ofDays(1).toMillis();

    @Test
    void dropsOnlyRawPingsOfFeedsWithRetentionPastTheirAge() {
        TestClock clock = new TestClock(NOW);
        RetentionFilter filter = new RetentionFilter(clock);
        filter.setRetention(1, Duration.ofDays(7));
        long old = NOW.toEpochMilli() - 8 * DAY;
        long recent = NOW.toEpochMilli() - 6 * DAY;
        assertTrue(filter.shouldDrop(Keys.vehiclePing(1, "a", old), new byte[0]));
        assertTrue(filter.shouldDrop(Keys.routePing(1, "R", old, "a"), new byte[0]));
        assertFalse(filter.shouldDrop(Keys.vehiclePing(1, "a", recent), new byte[0]));
        assertFalse(filter.shouldDrop(Keys.vehiclePing(2, "a", old), new byte[0]));
        assertFalse(filter.shouldDrop(Keys.stopArrival(1, "R", "S", old, "a"), new byte[0]));
        assertFalse(filter.shouldDrop(Keys.hourlySummary(1, "R", "S", old - old % 3_600_000, 0), new byte[0]));
        assertFalse(filter.shouldDrop(new byte[] {0, 1, 0x7F}, new byte[0]));

        clock.advance(Duration.ofDays(2));
        assertTrue(filter.shouldDrop(Keys.vehiclePing(1, "a", recent), new byte[0]));
        filter.clearRetention(1);
        assertFalse(filter.shouldDrop(Keys.vehiclePing(1, "a", old), new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> filter.setRetention(1, Duration.ZERO));
    }

    @Test
    void expiredPingsLeaveTheStoreWhenCompactionReachesThem() throws IOException {
        // Two days before NOW, the "old" pings are six days old and still kept.
        TestClock clock = new TestClock(NOW.minus(Duration.ofDays(2)));
        RetentionFilter filter = new RetentionFilter(clock);
        filter.setRetention(1, Duration.ofDays(7));
        Options options = Options.defaults().withMemtableBytes(8 * 1024).withBackgroundWork(false)
                .withTargetFileBytes(8 * 1024).withLevelOneBytes(32 * 1024).withCompactionFilter(filter)
                .withMaxFileAge(Duration.ofHours(1)).withClock(clock);
        SimStorage disk = new SimStorage(3);
        long old = NOW.toEpochMilli() - 8 * DAY;
        long recent = NOW.toEpochMilli() - DAY;
        try (SedimentPingStore store = new SedimentPingStore(Sediment.open(disk, options))) {
            List<Ping> pings = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                pings.add(PingStoreContract.ping(1, "a", old + i * 1000L, "R"));
                pings.add(PingStoreContract.ping(1, "a", recent + i * 1000L, "R"));
                pings.add(PingStoreContract.ping(2, "a", old + i * 1000L, "R"));
            }
            store.write(pings);
            // Filler from another feed pushes the pings above out of memory into table files.
            fill(store, 3, 2000);
            assertEquals(200, store.vehicleTrack(1, "a", old, old + DAY, 10_000).size());

            // Two days on they are eight days old, and every table is past its maximum age, so the next flush
            // starts rewriting them through the filter.
            clock.advance(Duration.ofDays(2));
            fill(store, 3, 2000);

            assertEquals(0, store.vehicleTrack(1, "a", old, old + DAY, 10_000).size());
            assertEquals(0, store.routePings(1, "R", old, old + DAY, 10_000).size());
            assertEquals(200, store.vehicleTrack(1, "a", recent, recent + DAY, 10_000).size());
            assertEquals(200, store.routePings(1, "R", recent, recent + DAY, 10_000).size());
            assertEquals(200, store.vehicleTrack(2, "a", old, old + DAY, 10_000).size());
        }
    }

    private static void fill(PingStore store, int feed, int count) throws IOException {
        for (int i = 0; i < count; i += 50) {
            List<Ping> batch = new ArrayList<>();
            for (int j = i; j < i + 50; j++) {
                batch.add(PingStoreContract.ping(feed, "filler" + j % 7, NOW.toEpochMilli() + j * 1000L, "F"));
            }
            store.write(batch);
        }
    }
}
