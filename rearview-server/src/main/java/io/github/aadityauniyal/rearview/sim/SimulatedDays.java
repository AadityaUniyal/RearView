package io.github.aadityauniyal.rearview.sim;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * A simulated city day after day: each service day is a messy simulation of its own, made from the seed and the
 * date, so the same day comes out the same whether it is replayed into history or run on the wall clock.
 */
public final class SimulatedDays {

    /**
     * When one service day hands over to the next, in local time. The synthetic city's trips all start after it
     * and end before it the next morning.
     */
    public static final Duration DAY_STARTS = Duration.ofHours(4);

    private final StaticGtfs city;
    private final long seed;
    private final ZoneId zone;

    /** @param city a city with a time zone, which places its service days in time */
    public SimulatedDays(StaticGtfs city, long seed) {
        this.city = Objects.requireNonNull(city, "city");
        this.seed = seed;
        this.zone = city.timezone().orElseThrow(() -> new IllegalArgumentException("the city needs a time zone"));
    }

    public StaticGtfs city() {
        return city;
    }

    public ZoneId zone() {
        return zone;
    }

    /** The simulation of one service day. */
    public FeedSimulator day(LocalDate date) {
        return new FeedSimulator(city, SimulationOptions.messy(seed + date.toEpochDay(),
                SimulationOptions.serviceDay(date, zone)));
    }

    /** The service day running at a moment: before {@link #DAY_STARTS} local time it is still the day before. */
    public LocalDate serviceDayAt(Instant moment) {
        return moment.atZone(zone).minus(DAY_STARTS).toLocalDate();
    }
}
