package io.github.aadityauniyal.rearview.reliability;

import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.ingest.LateHours;
import java.io.IOException;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongUnaryOperator;

/** Marks the finished hours that late pings fall in, in a feed's reliability store. */
public final class LateHourMarker implements LateHours {

    private final int feed;
    private final ReliabilityStore store;
    private final LongUnaryOperator hourOf;

    /** @param hourOf the start of the feed's hour a time falls in, as its summarizer counts hours */
    public LateHourMarker(int feed, ReliabilityStore store, LongUnaryOperator hourOf) {
        this.feed = feed;
        this.store = store;
        this.hourOf = hourOf;
    }

    @Override
    public int beforeWrite(List<Ping> pings) throws IOException {
        return mark(pings);
    }

    @Override
    public void afterWrite(List<Ping> pings) throws IOException {
        mark(pings);
    }

    private int mark(List<Ping> pings) throws IOException {
        OptionalLong watermark = store.watermark(feed);
        if (watermark.isEmpty()) {
            return 0;
        }
        Set<Long> hours = new TreeSet<>();
        int late = 0;
        for (Ping ping : pings) {
            if (ping.timestampMillis() < watermark.getAsLong()) {
                hours.add(hourOf.applyAsLong(ping.timestampMillis()));
                late++;
            }
        }
        if (!hours.isEmpty()) {
            store.markLate(feed, hours);
        }
        return late;
    }
}
