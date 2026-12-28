package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.Bytes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class KeysTest {

    private static final String[] VEHICLES = {"1", "12", "2", "1a", "", "DL1PC0001", "बस", "\u0000", "\uFFFF"};

    private static boolean inside(byte[] key, byte[] from, byte[] to) {
        return Bytes.compare(key, from) >= 0 && (to == null || Bytes.compare(key, to) < 0);
    }

    @Test
    void vehicleKeysRoundTrip() {
        byte[] key = Keys.vehiclePing(513, "DL1PC0001", 1_800_000_000_123L);
        assertEquals(new Keys.VehicleKey(513, "DL1PC0001", 1_800_000_000_123L), Keys.readVehiclePing(key));
        assertEquals(513, Keys.feedOf(key));
        assertEquals(KeySpace.PINGS_BY_VEHICLE, Keys.spaceOf(key));
        assertEquals(1_800_000_000_123L, Keys.timeOf(key));
        assertArrayEquals(new byte[] {2, 1, 1, 0, 1, 'x', 0, 0, 0, 0, 0, 0, 0, 9}, Keys.vehiclePing(513, "x", 9));
    }

    @Test
    void routeKeysRoundTripAndEveryKeyHasItsTime() {
        byte[] key = Keys.routePing(1, "534", 77, "bus");
        assertEquals(new Keys.RouteKey(1, "534", 77, "bus"), Keys.readRoutePing(key));
        assertEquals(77, Keys.timeOf(key));
        assertEquals(88, Keys.timeOf(Keys.stopArrival(1, "534", "S1", 88, "bus")));
        assertEquals(3_600_000, Keys.timeOf(Keys.hourlySummary(1, "534", "S1", 3_600_000, 0)));
        assertThrows(IllegalArgumentException.class, () -> Keys.readRoutePing(Keys.vehiclePing(1, "v", 1)));
        assertThrows(IllegalArgumentException.class, () -> Keys.hourlySummary(1, "r", "s", 1000, 0));
        assertThrows(IllegalArgumentException.class, () -> Keys.vehiclePing(1, "v", -1));
        assertThrows(IllegalArgumentException.class, () -> Keys.vehiclePing(70_000, "v", 1));
    }

    @Test
    void arrivalSummaryAndStateKeysRoundTrip() {
        assertEquals(new Keys.ArrivalKey(3, "534", "S1", 88, "bus"),
                Keys.readStopArrival(Keys.stopArrival(3, "534", "S1", 88, "bus")));
        for (int direction : new int[] {0, 1, Ping.NONE}) {
            assertEquals(new Keys.SummaryKey(3, "534", "S1", 7_200_000, direction),
                    Keys.readHourlySummary(Keys.hourlySummary(3, "534", "S1", 7_200_000, direction)));
        }
        assertThrows(IllegalArgumentException.class, () -> Keys.hourlySummary(3, "534", "S1", 0, 2));
        // One hour's directions sit together, after the hour starts and before the next hour.
        byte[] from = Keys.hourlySummariesFrom(3, "534", "S1", 7_200_000);
        byte[] next = Keys.hourlySummariesFrom(3, "534", "S1", 10_800_000);
        for (int direction : new int[] {0, 1, Ping.NONE}) {
            byte[] key = Keys.hourlySummary(3, "534", "S1", 7_200_000, direction);
            assertTrue(Bytes.compare(from, key) < 0 && Bytes.compare(key, next) < 0);
        }
        assertEquals(7_200_000, Keys.readLateHour(Keys.lateHour(3, 7_200_000)));
        assertTrue(Bytes.compare(Keys.lateHoursPrefix(3), Keys.lateHour(3, 0)) < 0);
        assertEquals(KeySpace.FEED_STATE, Keys.spaceOf(Keys.watermark(3)));
        assertEquals(KeySpace.FEED_STATE, Keys.spaceOf(Keys.hourManifest(3, 0)));
        assertThrows(IllegalArgumentException.class, () -> Keys.readLateHour(Keys.watermark(3)));
        assertThrows(IllegalArgumentException.class, () -> Keys.timeOf(Keys.watermark(3)));
        assertThrows(IllegalArgumentException.class, () -> Keys.hourManifest(3, 1));
    }

    /** Random keys of every space and feed, sorted as the engine sorts them. */
    private static List<byte[]> mixedKeys(Random random) {
        List<byte[]> keys = new ArrayList<>();
        int[] feeds = {0, 1, 255, 256, 65_535};
        for (int i = 0; i < 4000; i++) {
            int feed = feeds[random.nextInt(feeds.length)];
            String a = VEHICLES[random.nextInt(VEHICLES.length)];
            String b = VEHICLES[random.nextInt(VEHICLES.length)];
            long t = random.nextInt(3) == 0 ? random.nextLong() >>> 1 : random.nextInt(1000) * 3_600_000L;
            switch (random.nextInt(4)) {
                case 0 -> keys.add(Keys.vehiclePing(feed, a, t));
                case 1 -> keys.add(Keys.routePing(feed, a, t, b));
                case 2 -> keys.add(Keys.stopArrival(feed, a, b, t, "v"));
                default -> keys.add(Keys.hourlySummary(feed, a, b, (t / 3_600_000) * 3_600_000, 1));
            }
        }
        keys.sort(Bytes.COMPARATOR);
        return keys;
    }

    @Test
    void adminKeysLieInTheServersOwnRangeAfterEveryFeed() {
        byte[] key = Keys.admin("asha");
        assertEquals("asha", Keys.readAdmin(key));
        assertEquals(Keys.SERVER, Keys.feedOf(key));
        assertEquals(KeySpace.ADMINS, Keys.spaceOf(key));
        assertTrue(Bytes.compare(Keys.prefixEnd(Keys.feedPrefix(Keys.SERVER - 1)), key) <= 0,
                "after the last feed's range");
        assertThrows(IllegalArgumentException.class, () -> Keys.readAdmin(Keys.watermark(3)));
    }

    @Test
    void feedSettingsAndServerStateLieInTheServersOwnRange() {
        byte[] feed = Keys.feedSettings("delhi-buses");
        assertEquals("delhi-buses", Keys.readFeedSettings(feed));
        assertEquals(Keys.SERVER, Keys.feedOf(feed));
        assertEquals(KeySpace.FEEDS, Keys.spaceOf(feed));
        assertEquals(KeySpace.SERVER_STATE, Keys.spaceOf(Keys.nextFeedNumber()));
        assertEquals(Keys.SERVER, Keys.feedOf(Keys.nextFeedNumber()));
        assertTrue(Bytes.compare(Keys.admin("zzz"), feed) < 0, "after the admin accounts");
        assertEquals(KeySpace.FEED_KEYS, Keys.spaceOf(Keys.feedKey("delhi-buses")));
        assertTrue(Bytes.compare(Keys.nextFeedNumber(), Keys.feedKey("delhi-buses")) < 0, "after the settings");
        assertThrows(IllegalArgumentException.class, () -> Keys.readFeedSettings(Keys.admin("asha")));
    }

    @Test
    void feedsAndSpacesAreContiguousAndInOrder() {
        List<byte[]> keys = mixedKeys(new Random(1));
        Comparator<byte[]> byFeedThenSpace = Comparator.<byte[]>comparingInt(Keys::feedOf)
                .thenComparingInt(k -> Keys.spaceOf(k).tag());
        for (int i = 1; i < keys.size(); i++) {
            assertTrue(byFeedThenSpace.compare(keys.get(i - 1), keys.get(i)) <= 0);
        }
    }

    @Test
    void aVehiclesPingsAreOneRangeInTimeOrderAndNoOtherVehicleIsInside() {
        List<byte[]> keys = mixedKeys(new Random(2));
        for (String vehicle : VEHICLES) {
            byte[] from = Keys.vehiclePrefix(1, vehicle);
            byte[] to = Keys.prefixEnd(from);
            long previous = -1;
            for (byte[] key : keys) {
                if (inside(key, from, to)) {
                    Keys.VehicleKey parts = Keys.readVehiclePing(key);
                    assertEquals(1, parts.feed());
                    assertEquals(vehicle, parts.vehicleId());
                    assertTrue(parts.timeMillis() >= previous);
                    previous = parts.timeMillis();
                }
            }
        }
    }

    @Test
    void aTimeWindowOnARouteIsOneRangeAcrossVehicles() {
        List<byte[]> keys = mixedKeys(new Random(3));
        long from = 100 * 3_600_000L;
        long to = 400 * 3_600_000L;
        for (String route : VEHICLES) {
            byte[] start = Keys.routePingsFrom(256, route, from);
            byte[] end = Keys.routePingsFrom(256, route, to);
            long previous = -1;
            for (byte[] key : keys) {
                boolean candidate = Keys.feedOf(key) == 256 && Keys.spaceOf(key) == KeySpace.PINGS_BY_ROUTE;
                Keys.RouteKey parts = candidate ? Keys.readRoutePing(key) : null;
                boolean wanted = candidate && parts.routeId().equals(route) && parts.timeMillis() >= from
                        && parts.timeMillis() < to;
                assertEquals(wanted, inside(key, start, end), "route " + route);
                if (wanted) {
                    assertTrue(parts.timeMillis() >= previous);
                    previous = parts.timeMillis();
                }
            }
        }
    }

    @Test
    void arrivalsAndSummariesAtAStopAreInTimeOrder() {
        List<byte[]> keys = mixedKeys(new Random(4));
        for (KeySpace space : List.of(KeySpace.STOP_ARRIVALS, KeySpace.HOURLY_SUMMARIES)) {
            byte[] from = space == KeySpace.STOP_ARRIVALS ? Keys.stopArrivalsFrom(0, "1", "12", 0)
                    : Keys.hourlySummariesFrom(0, "1", "12", 0);
            byte[] to = Keys.prefixEnd(java.util.Arrays.copyOf(from, from.length - 8));
            long previous = -1;
            for (byte[] key : keys) {
                if (inside(key, from, to)) {
                    long time = Keys.timeOf(key);
                    assertTrue(time >= previous);
                    previous = time;
                }
            }
        }
    }

    @Test
    void prefixEndsAreTight() {
        assertArrayEquals(new byte[] {0, 2}, Keys.prefixEnd(new byte[] {0, 1}));
        assertArrayEquals(new byte[] {1}, Keys.prefixEnd(new byte[] {0, (byte) 0xFF}));
        assertNull(Keys.prefixEnd(new byte[] {(byte) 0xFF, (byte) 0xFF}));
        assertNull(Keys.prefixEnd(Keys.feedPrefix(65_535)));
        assertArrayEquals(Keys.feedPrefix(2), Keys.prefixEnd(Keys.feedPrefix(1)));
        byte[] space = Keys.spacePrefix(1, KeySpace.PINGS_BY_VEHICLE);
        assertArrayEquals(Keys.spacePrefix(1, KeySpace.PINGS_BY_ROUTE), Keys.prefixEnd(space));
    }
}
