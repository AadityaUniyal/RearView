package io.github.aadityauniyal.rearview.bench.jmh;

import io.github.aadityauniyal.rearview.core.Ping;
import java.util.SplittableRandom;

/** Pings shaped like a real feed's: one per bus every 10 s, Delhi-style vehicle numbers, 300 routes. */
final class SyntheticPings {

    static final int FEED = 1;
    static final long START_MILLIS = 1_772_420_400_000L;
    static final long POLL_MILLIS = 10_000;
    static final int ROUTES = 300;

    private SyntheticPings() {
    }

    static String vehicle(int bus) {
        return String.format("DL1PC%04d", bus);
    }

    static String route(int bus) {
        return "R" + bus % ROUTES;
    }

    /** Bus {@code bus}'s {@code n}th ping, {@code n} polls after the start. */
    static Ping ping(int bus, int n) {
        long time = START_MILLIS + n * POLL_MILLIS;
        return new Ping(FEED, vehicle(bus), time, 28_600_000 + bus * 10 + n, 77_200_000 - bus * 10 + n,
                (bus * 37 + n) % 36_000, 600 + n % 900, route(bus), "T" + bus + "-" + n / 360, time + 4_000, false);
    }

    /** Shuffles {@code items} in place, the same way for the same seed. */
    static <T> void shuffle(T[] items, long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        for (int i = items.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            T swap = items[i];
            items[i] = items[j];
            items[j] = swap;
        }
    }
}
