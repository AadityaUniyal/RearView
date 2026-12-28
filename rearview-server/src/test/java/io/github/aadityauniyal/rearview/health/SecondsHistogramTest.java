package io.github.aadityauniyal.rearview.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SecondsHistogramTest {

    @Test
    void percentilesAreExactToTheSecond() {
        SecondsHistogram h = new SecondsHistogram(100);
        for (int i = 1; i <= 10; i++) {
            h.add(i);
        }
        assertEquals(5, h.percentile(0.5));
        assertEquals(9, h.percentile(0.9));
        assertEquals(10, h.percentile(1.0));
        assertEquals(1, h.percentile(0.0));
    }

    @Test
    void valuesAboveTheCeilingAreCountedApart() {
        SecondsHistogram h = new SecondsHistogram(10);
        h.add(5);
        h.add(50);
        h.add(500);
        assertEquals(3, h.count());
        assertEquals(2, h.over());
        assertEquals(11, h.percentile(0.9));
    }

    @Test
    void emptyAndNegative() {
        SecondsHistogram h = new SecondsHistogram(10);
        assertEquals(-1, h.percentile(0.5));
        assertThrows(IllegalArgumentException.class, () -> h.add(-1));
    }
}
