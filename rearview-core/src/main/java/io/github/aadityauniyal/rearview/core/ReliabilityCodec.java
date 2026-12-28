package io.github.aadityauniyal.rearview.core;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Values of the reliability key spaces. Each starts with a version byte, like a ping's, so the layout can change
 * without rewriting history.
 *
 * <pre>
 * arrival   version 2, flags u8 (bit 0: interpolated), direction i8, stop sequence i32, trip (u16 length + UTF-8)
 *           version 1 had no flags byte and is read as seen directly
 * summary   version 1, arrivals i32, actual (4 x i64), has scheduled u8, scheduled (4 x i64) if it has
 * manifest  version 1, count i32, then per group: route, stop (u16 length + UTF-8 each), direction i8
 * </pre>
 */
public final class ReliabilityCodec {

    private static final byte VERSION = 1;
    private static final byte ARRIVAL_VERSION = 2;
    private static final byte INTERPOLATED = 1;

    private ReliabilityCodec() {
    }

    /** A route, direction and stop that a finished hour wrote. */
    public record Group(String routeId, int directionId, String stopId) {
    }

    public static byte[] encodeArrival(StopArrival arrival) {
        byte[] trip = arrival.tripId().getBytes(StandardCharsets.UTF_8);
        ByteBuffer out = ByteBuffer.allocate(1 + 1 + 1 + 4 + 2 + trip.length);
        out.put(ARRIVAL_VERSION).put(arrival.interpolated() ? INTERPOLATED : 0)
                .put((byte) arrival.directionId()).putInt(arrival.stopSequence());
        putId(out, trip);
        return out.array();
    }

    public static StopArrival decodeArrival(Keys.ArrivalKey key, byte[] value) {
        if (value.length == 0 || (value[0] != VERSION && value[0] != ARRIVAL_VERSION)) {
            throw new IllegalArgumentException("unknown value version " + (value.length == 0 ? "(empty)" : value[0]));
        }
        ByteBuffer in = ByteBuffer.wrap(value);
        try {
            boolean interpolated = false;
            if (in.get() == ARRIVAL_VERSION) {
                byte flags = in.get();
                if ((flags & ~INTERPOLATED) != 0) {
                    throw new IllegalArgumentException("unknown arrival flags " + flags);
                }
                interpolated = flags == INTERPOLATED;
            }
            StopArrival arrival = new StopArrival(key.feed(), key.routeId(), in.get(), key.stopId(), in.getInt(),
                    id(in), key.vehicleId(), key.arrivalMillis(), interpolated);
            end(in);
            return arrival;
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("arrival value is too short", e);
        }
    }

    public static byte[] encodeSummary(HourlySummary summary) {
        ByteBuffer out = ByteBuffer.allocate(1 + 4 + 32 + 1 + (summary.scheduled().isPresent() ? 32 : 0));
        out.put(VERSION).putInt(summary.arrivals());
        putStats(out, summary.actual());
        out.put((byte) (summary.scheduled().isPresent() ? 1 : 0));
        summary.scheduled().ifPresent(stats -> putStats(out, stats));
        return out.array();
    }

    public static HourlySummary decodeSummary(Keys.SummaryKey key, byte[] value) {
        ByteBuffer in = open(value);
        try {
            int arrivals = in.getInt();
            WaitStats actual = stats(in);
            byte has = in.get();
            if (has != 0 && has != 1) {
                throw new IllegalArgumentException("bad scheduled flag " + has);
            }
            Optional<WaitStats> scheduled = has == 1 ? Optional.of(stats(in)) : Optional.empty();
            end(in);
            return new HourlySummary(key.feed(), key.routeId(), key.directionId(), key.stopId(),
                    key.hourStartMillis(), arrivals, actual, scheduled);
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("summary value is too short", e);
        }
    }

    public static byte[] encodeManifest(List<Group> groups) {
        List<byte[]> ids = new ArrayList<>();
        int size = 1 + 4;
        for (Group group : groups) {
            byte[] route = group.routeId().getBytes(StandardCharsets.UTF_8);
            byte[] stop = group.stopId().getBytes(StandardCharsets.UTF_8);
            ids.add(route);
            ids.add(stop);
            size += 2 + route.length + 2 + stop.length + 1;
        }
        ByteBuffer out = ByteBuffer.allocate(size);
        out.put(VERSION).putInt(groups.size());
        for (int i = 0; i < groups.size(); i++) {
            putId(out, ids.get(2 * i));
            putId(out, ids.get(2 * i + 1));
            out.put((byte) groups.get(i).directionId());
        }
        return out.array();
    }

    public static List<Group> decodeManifest(byte[] value) {
        ByteBuffer in = open(value);
        try {
            int count = in.getInt();
            if (count < 0) {
                throw new IllegalArgumentException("bad manifest count " + count);
            }
            List<Group> groups = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String route = id(in);
                String stop = id(in);
                groups.add(new Group(route, in.get(), stop));
            }
            end(in);
            return groups;
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("manifest value is too short", e);
        }
    }

    private static void putStats(ByteBuffer out, WaitStats stats) {
        out.putLong(stats.headways()).putLong(stats.sumSeconds()).putLong(stats.sumSquares())
                .putLong(stats.maxSeconds());
    }

    private static WaitStats stats(ByteBuffer in) {
        return new WaitStats(in.getLong(), in.getLong(), in.getLong(), in.getLong());
    }

    private static void putId(ByteBuffer out, byte[] id) {
        if (id.length > 0xFFFF) {
            throw new IllegalArgumentException("id too long");
        }
        out.putShort((short) id.length).put(id);
    }

    private static String id(ByteBuffer in) {
        byte[] bytes = new byte[in.getShort() & 0xFFFF];
        in.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static ByteBuffer open(byte[] value) {
        if (value.length == 0 || value[0] != VERSION) {
            throw new IllegalArgumentException("unknown value version " + (value.length == 0 ? "(empty)" : value[0]));
        }
        ByteBuffer in = ByteBuffer.wrap(value);
        in.get();
        return in;
    }

    private static void end(ByteBuffer in) {
        if (in.hasRemaining()) {
            throw new IllegalArgumentException("value has " + in.remaining() + " extra bytes");
        }
    }
}
