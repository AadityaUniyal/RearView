package io.github.aadityauniyal.rearview.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class LatenciesTest {

    @Test
    void percentilesAreExactByNearestRank() {
        Latencies latencies = new Latencies();
        for (int i = 100; i >= 1; i--) {
            latencies.add(i * 1000L);
        }
        assertEquals(100, latencies.count());
        assertEquals(50_000, latencies.percentile(0.5));
        assertEquals(99_000, latencies.percentile(0.99));
        assertEquals(100_000, latencies.max());
        assertEquals(1_000, latencies.percentile(0.001));
        assertEquals("50 / 99 / 100 us", latencies.summary());
    }

    @Test
    void growsPastItsFirstArrayAndStaysSortedAfterMoreAreAdded() {
        Latencies latencies = new Latencies();
        for (int i = 0; i < 5000; i++) {
            latencies.add(i);
        }
        assertEquals(4999, latencies.max());
        latencies.add(1_000_000);
        assertEquals(1_000_000, latencies.max());
    }

    @Test
    void anEmptyRecordSaysSo() {
        Latencies latencies = new Latencies();
        assertEquals(-1, latencies.percentile(0.5));
        assertEquals("none", latencies.summary());
        assertThrows(IllegalArgumentException.class, () -> latencies.percentile(0));
        assertThrows(IllegalArgumentException.class, () -> latencies.add(-1));
    }
}
