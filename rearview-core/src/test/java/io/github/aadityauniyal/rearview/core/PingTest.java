package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class PingTest {

    static Ping sample() {
        return Ping.of(7, "DL1PC0001", 1_800_000_000_000L, 28.613912, 77.209023, 271.257, 8.333, "534", "T-0815",
                1_800_000_003_250L, false);
    }

    @Test
    void convertsFeedUnitsToStoredUnits() {
        Ping ping = sample();
        assertEquals(28_613_912, ping.latitudeE6());
        assertEquals(77_209_023, ping.longitudeE6());
        assertEquals(27_126, ping.bearingCentidegrees());
        assertEquals(833, ping.speedCmPerSecond());
        assertEquals(28.613912, ping.latitude(), 1e-9);
        assertTrue(ping.hasRoute());
    }

    @Test
    void missingAndOutOfRangeFeedValues() {
        Ping ping = Ping.of(1, "v", 0, -33.5, 151.2, Double.NaN, Double.NaN, "", "", 0, true);
        assertEquals(Ping.NONE, ping.bearingCentidegrees());
        assertEquals(Ping.NONE, ping.speedCmPerSecond());
        assertFalse(ping.hasRoute());
        assertEquals(0, Ping.of(1, "v", 0, 0.1, 0.1, 359.999, 1e9, "", "", 0, false).bearingCentidegrees());
        assertEquals(Ping.MAX_SPEED, Ping.of(1, "v", 0, 0.1, 0.1, -90, 1e9, "", "", 0, false).speedCmPerSecond());
        assertEquals(27_000, Ping.of(1, "v", 0, 0.1, 0.1, -90, 1, "", "", 0, false).bearingCentidegrees());
    }

    @Test
    void roundTripsThroughItsValue() {
        Ping ping = sample();
        byte[] value = PingCodec.encodeValue(ping);
        assertEquals(PingCodec.VERSION, value[0]);
        assertEquals(ping, PingCodec.decode(7, "DL1PC0001", 1_800_000_000_000L, value));

        Ping bare = Ping.of(65_535, "बस-१", 5, -89.999999, -179.999999, Double.NaN, Double.NaN, "", "", 9, true);
        assertEquals(bare, PingCodec.decode(65_535, "बस-१", 5, PingCodec.encodeValue(bare)));
    }

    @Test
    void longestIdsStillRoundTrip() {
        String id = "x".repeat(Ping.MAX_ID_BYTES);
        Ping ping = new Ping(1, id, 1, 0, 0, Ping.NONE, Ping.NONE, id, id, 1, false);
        assertEquals(ping, PingCodec.decode(1, id, 1, PingCodec.encodeValue(ping)));
    }

    @Test
    void refusesWhatCannotBeStored() {
        assertThrows(IllegalArgumentException.class,
                () -> new Ping(65_536, "v", 0, 0, 0, Ping.NONE, Ping.NONE, "", "", 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new Ping(1, "", 0, 0, 0, Ping.NONE, Ping.NONE, "", "", 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new Ping(1, "v", -1, 0, 0, Ping.NONE, Ping.NONE, "", "", 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new Ping(1, "v", 0, 90_000_001, 0, Ping.NONE, Ping.NONE, "", "", 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new Ping(1, "v", 0, 0, 0, 36_000, Ping.NONE, "", "", 0, false));
        // 128 two-byte characters are 256 bytes.
        assertThrows(IllegalArgumentException.class,
                () -> new Ping(1, "é".repeat(128), 0, 0, 0, Ping.NONE, Ping.NONE, "", "", 0, false));
    }

    @Test
    void refusesDamagedValues() {
        byte[] value = PingCodec.encodeValue(sample());
        assertThrows(IllegalArgumentException.class,
                () -> PingCodec.decode(7, "v", 1, Arrays.copyOf(value, value.length - 1)));
        assertThrows(IllegalArgumentException.class,
                () -> PingCodec.decode(7, "v", 1, Arrays.copyOf(value, value.length + 1)));
        byte[] future = value.clone();
        future[0] = 2;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> PingCodec.decode(7, "v", 1, future));
        assertTrue(e.getMessage().contains("version 2"));
    }
}
