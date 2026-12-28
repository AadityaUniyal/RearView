package io.github.aadityauniyal.rearview.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Builds and reads RearView's keys. Every key starts with the feed number, then a {@link KeySpace} tag:
 *
 * <pre>
 * pings by vehicle   feed u16, 0x01, vehicle, time u64
 * pings by route     feed u16, 0x02, route, time u64, vehicle
 * stop arrivals      feed u16, 0x03, route, stop, arrival time u64, vehicle
 * hourly summaries   feed u16, 0x04, route, stop, hour start u64, direction u8
 * feed state         feed u16, 0x05, 0x01                      the watermark
 *                    feed u16, 0x05, 0x02, hour start u64      what a finished hour wrote
 *                    feed u16, 0x05, 0x03, hour start u64      an hour that late pings changed
 *                    feed u16, 0x05, 0x04                      when a snapshot was last stored
 * admin accounts     0xFFFF, 0x10, name
 * feeds              0xFFFF, 0x11, feed id
 * server state       0xFFFF, 0x12, 0x01                        the next feed number
 * feed keys          0xFFFF, 0x13, feed id                     sealed with the master key
 * </pre>
 *
 * The feed number 0xFFFF, {@link #SERVER}, is never given to a feed: its range holds the server's own records.
 *
 * Numbers are big-endian and times are ms since 1970, so byte order is numeric order and any time range is one
 * contiguous scan. Ids are a u16 length followed by UTF-8. The length makes each id end unambiguously: the keys
 * of vehicle "12" can never fall inside the range of vehicle "1", which a bare prefix would allow. The price is
 * that ids sort by length before content, which no query depends on.
 */
public final class Keys {

    /** The id whose range holds the server's own records, such as admin accounts. No feed has it. */
    public static final int SERVER = 0xFFFF;

    private Keys() {
    }

    /** An admin account's key. */
    public static byte[] admin(String name) {
        return new Builder(SERVER, KeySpace.ADMINS).id(name).bytes();
    }

    /** The name in an admin account's key. */
    public static String readAdmin(byte[] key) {
        return serverId(key, KeySpace.ADMINS);
    }

    /** The key of a feed's settings, by the feed's id. */
    public static byte[] feedSettings(String feedId) {
        return new Builder(SERVER, KeySpace.FEEDS).id(feedId).bytes();
    }

    /** The feed id in a feed settings key. */
    public static String readFeedSettings(byte[] key) {
        return serverId(key, KeySpace.FEEDS);
    }

    /** The key under which a feed's sealed key is kept, apart from its settings. */
    public static byte[] feedKey(String feedId) {
        return new Builder(SERVER, KeySpace.FEED_KEYS).id(feedId).bytes();
    }

    /** Where the next feed number is kept, so a removed feed's number, and its data, are never given to another. */
    public static byte[] nextFeedNumber() {
        return new Builder(SERVER, KeySpace.SERVER_STATE).tag(0x01).bytes();
    }

    private static String serverId(byte[] key, KeySpace space) {
        ByteBuffer in = expect(key, space);
        if (feedOf(key) != SERVER) {
            throw new IllegalArgumentException("not a key of the server's own range");
        }
        String id = id(in);
        end(in);
        return id;
    }

    /** A ping's key in the vehicle space. */
    public static byte[] vehiclePing(int feed, String vehicleId, long timeMillis) {
        return new Builder(feed, KeySpace.PINGS_BY_VEHICLE).id(vehicleId).time(timeMillis).bytes();
    }

    /** Everything about one vehicle starts with this. */
    public static byte[] vehiclePrefix(int feed, String vehicleId) {
        return new Builder(feed, KeySpace.PINGS_BY_VEHICLE).id(vehicleId).bytes();
    }

    /** A ping's entry in the route index. */
    public static byte[] routePing(int feed, String routeId, long timeMillis, String vehicleId) {
        return new Builder(feed, KeySpace.PINGS_BY_ROUTE).id(routeId).time(timeMillis).id(vehicleId).bytes();
    }

    /** The first route index key at or after a time. */
    public static byte[] routePingsFrom(int feed, String routeId, long timeMillis) {
        return new Builder(feed, KeySpace.PINGS_BY_ROUTE).id(routeId).time(timeMillis).bytes();
    }

    public static byte[] stopArrival(int feed, String routeId, String stopId, long arrivalMillis, String vehicleId) {
        return new Builder(feed, KeySpace.STOP_ARRIVALS).id(routeId).id(stopId).time(arrivalMillis).id(vehicleId)
                .bytes();
    }

    public static byte[] stopArrivalsFrom(int feed, String routeId, String stopId, long arrivalMillis) {
        return new Builder(feed, KeySpace.STOP_ARRIVALS).id(routeId).id(stopId).time(arrivalMillis).bytes();
    }

    /** A summary's key. Direction comes last, so one scan over a stop's hours returns both directions. */
    public static byte[] hourlySummary(int feed, String routeId, String stopId, long hourStartMillis,
            int directionId) {
        return new Builder(feed, KeySpace.HOURLY_SUMMARIES).id(routeId).id(stopId).time(hour(hourStartMillis))
                .direction(directionId).bytes();
    }

    /** The first summary key of a stop for an hour starting at or after a time. */
    public static byte[] hourlySummariesFrom(int feed, String routeId, String stopId, long millis) {
        return new Builder(feed, KeySpace.HOURLY_SUMMARIES).id(routeId).id(stopId).time(millis).bytes();
    }

    /** Where a feed keeps its watermark. */
    public static byte[] watermark(int feed) {
        return new Builder(feed, KeySpace.FEED_STATE).tag(0x01).bytes();
    }

    /** Where a feed records what a finished hour wrote, so recomputing the hour can remove it. */
    public static byte[] hourManifest(int feed, long hourStartMillis) {
        return new Builder(feed, KeySpace.FEED_STATE).tag(0x02).time(hour(hourStartMillis)).bytes();
    }

    /** The mark on an hour that late pings changed. */
    public static byte[] lateHour(int feed, long hourStartMillis) {
        return new Builder(feed, KeySpace.FEED_STATE).tag(0x03).time(hour(hourStartMillis)).bytes();
    }

    /** All of a feed's late-hour marks start with this. */
    /** When the feed's last snapshot was stored, so a gap in polling can be told from a quick restart. */
    public static byte[] lastSnapshot(int feed) {
        return new Builder(feed, KeySpace.FEED_STATE).tag(0x04).bytes();
    }

    public static byte[] lateHoursPrefix(int feed) {
        return new Builder(feed, KeySpace.FEED_STATE).tag(0x03).bytes();
    }

    private static long hour(long millis) {
        if (millis % HourlySummary.QUARTER_HOUR_MILLIS != 0) {
            throw new IllegalArgumentException("not the start of an hour: " + millis);
        }
        return millis;
    }

    /** Every key of one feed starts with this. */
    public static byte[] feedPrefix(int feed) {
        return new Builder(feed, null).bytes();
    }

    /** Every key of one feed's key space starts with this. */
    public static byte[] spacePrefix(int feed, KeySpace space) {
        return new Builder(feed, space).bytes();
    }

    /**
     * The smallest key greater than every key that starts with a prefix, or null if there is none (a prefix of
     * only 0xFF bytes); null is an open upper bound for a scan.
     */
    public static byte[] prefixEnd(byte[] prefix) {
        byte[] end = prefix.clone();
        for (int i = end.length - 1; i >= 0; i--) {
            if (end[i] != (byte) 0xFF) {
                end[i]++;
                return java.util.Arrays.copyOf(end, i + 1);
            }
        }
        return null;
    }

    /** The feed number at the start of any key. */
    public static int feedOf(byte[] key) {
        return ByteBuffer.wrap(key).getShort() & 0xFFFF;
    }

    /** The key space of any key, or null if its tag is unknown. */
    public static KeySpace spaceOf(byte[] key) {
        return key.length < 3 ? null : KeySpace.of(key[2]);
    }

    /** The parts of a key in the vehicle space. */
    public record VehicleKey(int feed, String vehicleId, long timeMillis) {
    }

    public static VehicleKey readVehiclePing(byte[] key) {
        ByteBuffer in = expect(key, KeySpace.PINGS_BY_VEHICLE);
        VehicleKey parts = new VehicleKey(feedOf(key), id(in), in.getLong());
        end(in);
        return parts;
    }

    /** The parts of a key in the route space. */
    public record RouteKey(int feed, String routeId, long timeMillis, String vehicleId) {
    }

    public static RouteKey readRoutePing(byte[] key) {
        ByteBuffer in = expect(key, KeySpace.PINGS_BY_ROUTE);
        RouteKey parts = new RouteKey(feedOf(key), id(in), in.getLong(), id(in));
        end(in);
        return parts;
    }

    /** The parts of a key in the stop arrival space. */
    public record ArrivalKey(int feed, String routeId, String stopId, long arrivalMillis, String vehicleId) {
    }

    public static ArrivalKey readStopArrival(byte[] key) {
        ByteBuffer in = expect(key, KeySpace.STOP_ARRIVALS);
        ArrivalKey parts = new ArrivalKey(feedOf(key), id(in), id(in), in.getLong(), id(in));
        end(in);
        return parts;
    }

    /** The parts of a key in the hourly summary space. */
    public record SummaryKey(int feed, String routeId, String stopId, long hourStartMillis, int directionId) {
    }

    public static SummaryKey readHourlySummary(byte[] key) {
        ByteBuffer in = expect(key, KeySpace.HOURLY_SUMMARIES);
        SummaryKey parts = new SummaryKey(feedOf(key), id(in), id(in), in.getLong(), direction(in.get()));
        end(in);
        return parts;
    }

    /** The hour in a late-hour mark. */
    public static long readLateHour(byte[] key) {
        ByteBuffer in = expect(key, KeySpace.FEED_STATE);
        if (in.get() != 0x03) {
            throw new IllegalArgumentException("not a late-hour mark");
        }
        long hour = in.getLong();
        end(in);
        return hour;
    }

    private static int direction(byte b) {
        return b == (byte) 0xFF ? Ping.NONE : b;
    }

    /** The time stored in a key of any space, which every space has: the last u64 of the time-ordered part. */
    public static long timeOf(byte[] key) {
        KeySpace space = spaceOf(key);
        if (space == null) {
            throw new IllegalArgumentException("not a RearView key");
        }
        ByteBuffer in = ByteBuffer.wrap(key, 3, key.length - 3);
        switch (space) {
            case PINGS_BY_VEHICLE -> skipId(in);
            case PINGS_BY_ROUTE -> skipId(in);
            case STOP_ARRIVALS, HOURLY_SUMMARIES -> {
                skipId(in);
                skipId(in);
            }
            default -> throw new IllegalArgumentException("feed state keys have no time of their own");
        }
        return in.getLong();
    }

    private static ByteBuffer expect(byte[] key, KeySpace space) {
        if (spaceOf(key) != space) {
            throw new IllegalArgumentException("not a " + space + " key");
        }
        return ByteBuffer.wrap(key, 3, key.length - 3);
    }

    private static String id(ByteBuffer in) {
        int length = in.getShort() & 0xFFFF;
        byte[] bytes = new byte[length];
        in.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void skipId(ByteBuffer in) {
        int length = in.getShort() & 0xFFFF;
        in.position(in.position() + length);
    }

    private static void end(ByteBuffer in) {
        if (in.hasRemaining()) {
            throw new IllegalArgumentException("key has " + in.remaining() + " extra bytes");
        }
    }

    private static final class Builder {

        private final ByteArrayOutputStream out = new ByteArrayOutputStream(48);

        Builder(int feed, KeySpace space) {
            if (feed < 0 || feed > Ping.MAX_FEED) {
                throw new IllegalArgumentException("feed number must be 0 to 65535: " + feed);
            }
            out.write(feed >>> 8);
            out.write(feed);
            if (space != null) {
                out.write(space.tag());
            }
        }

        Builder id(String id) {
            byte[] bytes = id.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 0xFFFF) {
                throw new IllegalArgumentException("id too long for a key");
            }
            out.write(bytes.length >>> 8);
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
            return this;
        }

        Builder tag(int tag) {
            out.write(tag);
            return this;
        }

        /** 0, 1, or 0xFF for none, so none sorts after both directions. */
        Builder direction(int directionId) {
            if (directionId != Ping.NONE && directionId != 0 && directionId != 1) {
                throw new IllegalArgumentException("direction must be 0, 1 or NONE");
            }
            out.write(directionId == Ping.NONE ? 0xFF : directionId);
            return this;
        }

        Builder time(long millis) {
            if (millis < 0) {
                throw new IllegalArgumentException("times before 1970 cannot be keyed: " + millis);
            }
            for (int shift = 56; shift >= 0; shift -= 8) {
                out.write((int) (millis >>> shift));
            }
            return this;
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }
}
