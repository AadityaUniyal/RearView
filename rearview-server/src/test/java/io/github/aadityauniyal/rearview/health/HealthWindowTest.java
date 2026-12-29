package io.github.aadityauniyal.rearview.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.api.LiveFeedRunnerTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class HealthWindowTest {

    private static final Instant START = Instant.parse("2026-12-28T00:00:00Z");
    private static final Duration DAY = Duration.ofDays(1);

    private static void addAt(HealthWindow window, Instant at) {
        window.add(at, LiveFeedRunnerTest.positions(at));
    }

    @Test
    void measuresThePeriodUnderWayUntilItEnds() {
        HealthWindow window = new HealthWindow(START, DAY);
        addAt(window, START.plusSeconds(60));
        addAt(window, START.plusSeconds(90));

        List<HealthWindow.Period> periods = window.periods(START.plusSeconds(120), Optional.empty());
        assertEquals(1, periods.size());
        HealthWindow.Period now = periods.get(0);
        assertEquals(START, now.from());
        assertEquals(START.plusSeconds(120), now.to());
        assertFalse(now.complete());
        assertEquals(2, now.health().snapshots());
        assertEquals(1, now.health().vehiclesMax());
    }

    @Test
    void keepsTheWholePeriodBeforeAndForgetsOlderOnes() {
        HealthWindow window = new HealthWindow(START, DAY);
        addAt(window, START.plusSeconds(60));
        addAt(window, START.plus(DAY).plusSeconds(60));
        addAt(window, START.plus(DAY).plusSeconds(90));
        addAt(window, START.plus(DAY.multipliedBy(2)).plusSeconds(60));

        List<HealthWindow.Period> periods = window.periods(START.plus(DAY.multipliedBy(2)).plusSeconds(61),
                Optional.empty());
        assertEquals(2, periods.size());
        assertEquals(START.plus(DAY.multipliedBy(2)), periods.get(0).from());
        assertEquals(1, periods.get(0).health().snapshots());
        HealthWindow.Period before = periods.get(1);
        assertTrue(before.complete());
        assertEquals(START.plus(DAY), before.from());
        assertEquals(START.plus(DAY.multipliedBy(2)), before.to());
        assertEquals(2, before.health().snapshots());
    }

    @Test
    void aPeriodWithNothingInItShowsAsEmptyNotAsAnOlderOne() {
        HealthWindow window = new HealthWindow(START, DAY);
        addAt(window, START.plusSeconds(60));

        // Three days on, with no snapshot since: the day before is the empty third day, not the first.
        List<HealthWindow.Period> periods = window.periods(START.plus(DAY.multipliedBy(3)).plusSeconds(5),
                Optional.empty());
        assertEquals(START.plus(DAY.multipliedBy(3)), periods.get(0).from());
        assertEquals(0, periods.get(0).health().snapshots());
        assertEquals(START.plus(DAY.multipliedBy(2)), periods.get(1).from());
        assertEquals(0, periods.get(1).health().snapshots());
    }

    @Test
    void aPeriodMustHaveALength() {
        assertThrows(IllegalArgumentException.class, () -> new HealthWindow(START, Duration.ZERO));
    }
}
