package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ReliabilityCodecTest {

    private static final StopArrival SEEN = new StopArrival(3, "R", 1, "A", 7, "trip-1", "bus", 1_000L);
    private static final Keys.ArrivalKey KEY = Keys.readStopArrival(Keys.stopArrival(3, "R", "A", 1_000L, "bus"));

    private static StopArrival interpolated(StopArrival a) {
        return new StopArrival(a.feed(), a.routeId(), a.directionId(), a.stopId(), a.stopSequence(), a.tripId(),
                a.vehicleId(), a.arrivalMillis(), true);
    }

    @Test
    void arrivalsRoundTripWithTheirInterpolatedFlag() {
        assertEquals(SEEN, ReliabilityCodec.decodeArrival(KEY, ReliabilityCodec.encodeArrival(SEEN)));
        StopArrival estimated = interpolated(SEEN);
        assertEquals(estimated, ReliabilityCodec.decodeArrival(KEY, ReliabilityCodec.encodeArrival(estimated)));
    }

    @Test
    void readsVersionOneArrivalsAsSeenDirectly() {
        byte[] trip = "trip-1".getBytes(StandardCharsets.UTF_8);
        ByteBuffer v1 = ByteBuffer.allocate(1 + 1 + 4 + 2 + trip.length);
        v1.put((byte) 1).put((byte) 1).putInt(7).putShort((short) trip.length).put(trip);
        StopArrival read = ReliabilityCodec.decodeArrival(KEY, v1.array());
        assertEquals(SEEN, read);
        assertFalse(read.interpolated());
    }

    @Test
    void refusesUnknownVersionsAndFlags() {
        byte[] value = ReliabilityCodec.encodeArrival(SEEN);
        byte[] future = value.clone();
        future[0] = 3;
        assertThrows(IllegalArgumentException.class, () -> ReliabilityCodec.decodeArrival(KEY, future));
        byte[] flags = value.clone();
        flags[1] = 2;
        assertThrows(IllegalArgumentException.class, () -> ReliabilityCodec.decodeArrival(KEY, flags));
        ByteArrayOutputStream longer = new ByteArrayOutputStream();
        longer.writeBytes(value);
        longer.write(0);
        assertThrows(IllegalArgumentException.class, () -> ReliabilityCodec.decodeArrival(KEY, longer.toByteArray()));
        assertThrows(IllegalArgumentException.class, () -> ReliabilityCodec.decodeArrival(KEY, new byte[] {2, 0}));
        assertThrows(IllegalArgumentException.class, () -> ReliabilityCodec.decodeArrival(KEY, new byte[0]));
    }
}
