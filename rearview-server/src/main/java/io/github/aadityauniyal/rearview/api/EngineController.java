package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.sediment.EngineStats;
import io.github.aadityauniyal.sediment.Sediment;
import java.time.Clock;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * How the storage engine underneath is doing, for the page that shows how RearView works. Counters run from when
 * the engine was opened.
 */
@RestController
public class EngineController {

    /**
     * @param filesPerLevel        table files in each level, level 0 first
     * @param bytesPerLevel        bytes of table files in each level
     * @param userBytesWritten     keys and values handed to the engine
     * @param writeAmplification   bytes written to disk (log, flushes and compactions) per byte handed to it
     * @param spaceAmplification   bytes in all tables per byte in the deepest level that has any
     * @param stallMillis          time writes were held back so compaction could keep up
     * @param tableProbes          table files a lookup had to consider
     * @param filterSkips          of those, the ones a Bloom filter ruled out without reading them
     * @param blockCacheHits       data blocks queries needed that the block cache already held
     * @param blockCacheMisses     data blocks queries needed that had to be read from a table file
     * @param blockCacheBytes      memory the block cache holds now
     * @param blockCacheCapacity   the most it may hold; 0 when it is off
     */
    public record EngineView(String at, List<Long> filesPerLevel, List<Long> bytesPerLevel, long tableBytes,
            long userBytesWritten, long logBytesWritten, long flushBytesWritten, long compactionBytesRead,
            long compactionBytesWritten, double writeAmplification, double spaceAmplification, long flushes,
            long compactions, long writesDelayed, long waitsForFlush, long waitsForCompaction, long stallMillis,
            long tableProbes, long filterSkips, long blockCacheHits, long blockCacheMisses, long blockCacheBytes,
            long blockCacheCapacity) {
    }

    private final Engine engine;
    private final Clock clock;

    public EngineController(Engine engine, Clock clock) {
        this.engine = engine;
        this.clock = clock;
    }

    @GetMapping("/api/engine/stats")
    public EngineView stats() {
        Sediment sediment = engine.current()
                .orElseThrow(() -> new NotFoundException("this server keeps its data in memory, not in Sediment"));
        EngineStats s = sediment.stats();
        return new EngineView(clock.instant().toString(), s.filesPerLevel(), s.bytesPerLevel(), s.tableBytes(),
                s.userBytesWritten(), s.logBytesWritten(), s.flushBytesWritten(), s.compactionBytesRead(),
                s.compactionBytesWritten(), s.writeAmplification(), s.spaceAmplification(), s.flushes(),
                s.compactions(), s.writesDelayed(), s.waitsForFlush(), s.waitsForCompaction(), s.stallMillis(),
                s.tableProbes(), s.filterSkips(), s.blockCacheHits(), s.blockCacheMisses(), s.blockCacheBytes(),
                s.blockCacheCapacity());
    }
}
