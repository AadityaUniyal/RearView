package io.github.aadityauniyal.rearview.core;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * The bytes a ping is stored as. The vehicle, feed and timestamp are in the key, so the value holds the rest:
 *
 * <pre>
 * [version u8 = 1][flags u8][latitude i32][longitude i32][bearing u16][speed u16][received at u64]
 * [route id: length u8, UTF-8][trip id: length u8, UTF-8]
 * </pre>
 *
 * A bearing or speed of 0xFFFF means none; flag bit 0 means the timestamp came from the feed header. The version
 * byte comes first so a later format can be told apart from this one when it is read back.
 */
public final class PingCodec {

    static final byte VERSION = 1;
    private static final int FLAG_HEADER_TIME = 1;
    private static final int ABSENT = 0xFFFF;

    private PingCodec() {
    }

    public static byte[] encodeValue(Ping ping) {
        byte[] route = ping.routeId().getBytes(StandardCharsets.UTF_8);
        byte[] trip = ping.tripId().getBytes(StandardCharsets.UTF_8);
        ByteBuffer out = ByteBuffer.allocate(24 + route.length + trip.length);
        out.put(VERSION);
        out.put((byte) (ping.timestampFromHeader() ? FLAG_HEADER_TIME : 0));
        out.putInt(ping.latitudeE6());
        out.putInt(ping.longitudeE6());
        out.putShort((short) (ping.bearingCentidegrees() == Ping.NONE ? ABSENT : ping.bearingCentidegrees()));
        out.putShort((short) (ping.speedCmPerSecond() == Ping.NONE ? ABSENT : ping.speedCmPerSecond()));
        out.putLong(ping.receivedAtMillis());
        out.put((byte) route.length).put(route);
        out.put((byte) trip.length).put(trip);
        return out.array();
    }

    /** Rebuilds a ping from the parts its key holds and its value. */
    public static Ping decode(int feed, String vehicleId, long timestampMillis, byte[] value) {
        try {
            ByteBuffer in = ByteBuffer.wrap(value);
            byte version = in.get();
            if (version != VERSION) {
                throw new IllegalArgumentException("unknown ping format version " + version);
            }
            int flags = in.get();
            int latitude = in.getInt();
            int longitude = in.getInt();
            int bearing = Short.toUnsignedInt(in.getShort());
            int speed = Short.toUnsignedInt(in.getShort());
            long received = in.getLong();
            String route = string(in);
            String trip = string(in);
            if (in.hasRemaining()) {
                throw new IllegalArgumentException("ping value has " + in.remaining() + " extra bytes");
            }
            return new Ping(feed, vehicleId, timestampMillis, latitude, longitude,
                    bearing == ABSENT ? Ping.NONE : bearing, speed == ABSENT ? Ping.NONE : speed, route, trip,
                    received, (flags & FLAG_HEADER_TIME) != 0);
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("ping value is cut short", e);
        }
    }

    private static String string(ByteBuffer in) {
        int length = Byte.toUnsignedInt(in.get());
        byte[] bytes = new byte[length];
        in.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
