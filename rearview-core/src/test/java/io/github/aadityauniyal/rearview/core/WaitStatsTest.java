package io.github.aadityauniyal.rearview.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class WaitStatsTest {

    private static WaitStats of(long... seconds) {
        WaitStats stats = WaitStats.EMPTY;
        for (long s : seconds) {
            stats = stats.plus(s);
        }
        return stats;
    }

    @Test
    void evenHeadwaysGiveHalfTheHeadwayAndBunchingDoublesIt() {
        WaitStats even = of(600, 600, 600, 600, 600, 600);
        WaitStats bunched = of(0, 1200, 0, 1200, 0, 1200);
        assertEquals(OptionalDouble.of(600), even.meanHeadwaySeconds());
        assertEquals(OptionalDouble.of(600), bunched.meanHeadwaySeconds(), "the same number of buses");
        assertEquals(OptionalDouble.of(300), even.averageWaitSeconds());
        assertEquals(OptionalDouble.of(600), bunched.averageWaitSeconds());
        assertEquals(OptionalDouble.of(300), bunched.excessOver(even));
        assertEquals(OptionalDouble.of(-300), even.excessOver(bunched));
        assertEquals(1200, bunched.maxSeconds());
    }

    @Test
    void sumsCombineExactlyAcrossHours() {
        WaitStats morning = of(300, 420, 180);
        WaitStats evening = of(900, 60);
        assertEquals(of(300, 420, 180, 900, 60), morning.plus(evening));
        // (300² + 420² + 180² + 900² + 60²) / (2 · 1860)
        assertEquals(1_112_400 / 3720.0, morning.plus(evening).averageWaitSeconds().getAsDouble(), 1e-9);
    }

    @Test
    void fromHeadways() {
        List<Headway> headways = new ArrayList<>();
        headways.add(new Headway(1, "R", 0, "A", 0, 600_000, "a", "b"));
        headways.add(new Headway(1, "R", 0, "A", 600_000, 1_500_400, "b", "c"));
        assertEquals(of(600, 900), WaitStats.of(headways));
    }

    @Test
    void nothingToAverageIsEmptyNotZero() {
        assertEquals(OptionalDouble.empty(), WaitStats.EMPTY.averageWaitSeconds());
        assertEquals(OptionalDouble.empty(), WaitStats.EMPTY.meanHeadwaySeconds());
        assertEquals(OptionalDouble.empty(), of(0, 0).averageWaitSeconds());
        assertEquals(OptionalDouble.of(0), of(0, 0).meanHeadwaySeconds());
        assertEquals(OptionalDouble.empty(), of(600).excessOver(WaitStats.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> WaitStats.EMPTY.plus(-1));
        assertThrows(IllegalArgumentException.class, () -> new WaitStats(-1, 0, 0, 0));
    }
}
