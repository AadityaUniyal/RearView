package io.github.aadityauniyal.rearview.bench.jmh;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.core.Ping;
import io.github.aadityauniyal.rearview.core.PingCodec;
import io.github.aadityauniyal.sediment.internal.Lookup;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Runs each benchmark's code once outside JMH, and checks it does the work it claims to measure. */
class BenchmarksTest {

    @Test
    void hotPathsDoTheirWork() throws Exception {
        HotPaths bench = new HotPaths();
        bench.setUp();
        for (int i = 0; i < 1_000; i++) {
            assertTrue(bench.bloomFilterHit(), "a filter never rules out a key it holds");
        }
        int ruledOut = 0;
        for (int i = 0; i < 10_000; i++) {
            if (!bench.bloomFilterMiss()) {
                ruledOut++;
            }
        }
        assertTrue(ruledOut > 9_000, "10 bits a key rules out about 99% of absent keys, not " + ruledOut);

        Lookup found = bench.memtableGet();
        assertEquals(Lookup.State.FOUND, found.state());
        assertTrue(bench.blockKeys.length > 10, "a 4 KB block holds many pings");
        bench.next = 0;
        for (int i = 0; i < bench.blockKeys.length; i++) {
            assertArrayEquals(bench.blockValues[i], bench.blockSeek(), "seek lands on the key it was given");
        }
        int before = bench.filling.size();
        bench.memtableAdd();
        assertEquals(before + 1, bench.filling.size());

        Ping ping = bench.decodePing();
        assertNotNull(ping);
        assertTrue(bench.encodePing().length > 0);
        for (int i = 0; i < 100; i++) {
            Ping original = bench.pings[i];
            assertEquals(original, PingCodec.decode(original.feed(), original.vehicleId(), original.timestampMillis(),
                    bench.values[i]));
        }
    }

    @Test
    void engineOpsDoTheirWork() throws Exception {
        EngineOps bench = new EngineOps();
        bench.setUp();
        try {
            assertNotNull(bench.getHit(), "the setup wrote every bus's hour");
            assertNull(bench.getMiss());
            List<Ping> track = bench.vehicleTrack();
            assertEquals(90, track.size(), "15 minutes of one bus at 10 s");
            List<Ping> route = bench.routeWindow();
            assertTrue(route.size() >= 90 * 3, "every bus on the route, 15 minutes each: " + route.size());

            assertEquals(EngineOps.SNAPSHOT, bench.writeSnapshot());
            Ping written = SyntheticPings.ping(0, EngineOps.POLLS);
            assertNotNull(bench.db.get(Keys.vehiclePing(written.feed(), written.vehicleId(), written.timestampMillis())),
                    "a write adds the poll after the setup's hour");
        } finally {
            bench.tearDown();
        }
        assertFalse(Files.exists(bench.directory), "the database is removed after the run");
    }
}
