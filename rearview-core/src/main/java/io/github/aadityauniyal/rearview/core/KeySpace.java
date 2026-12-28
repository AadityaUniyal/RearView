package io.github.aadityauniyal.rearview.core;

/** The kinds of record RearView keeps, each a contiguous range inside a feed's keys. */
public enum KeySpace {
    /** A ping, found by vehicle and time. */
    PINGS_BY_VEHICLE(0x01),
    /** An index entry pointing to a ping, found by route and time. */
    PINGS_BY_ROUTE(0x02),
    /** A bus reaching a stop. */
    STOP_ARRIVALS(0x03),
    /** One hour's wait figures at one stop, for one direction. */
    HOURLY_SUMMARIES(0x04),
    /** Bookkeeping: the watermark, what each finished hour wrote, and hours to recompute. */
    FEED_STATE(0x05);

    private final byte tag;

    KeySpace(int tag) {
        this.tag = (byte) tag;
    }

    public byte tag() {
        return tag;
    }

    /** The key space a tag names, or null for an unknown tag. */
    public static KeySpace of(byte tag) {
        for (KeySpace space : values()) {
            if (space.tag == tag) {
                return space;
            }
        }
        return null;
    }
}
