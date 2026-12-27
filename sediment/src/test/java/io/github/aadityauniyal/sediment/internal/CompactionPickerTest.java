package io.github.aadityauniyal.sediment.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.Options;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class CompactionPickerTest {

    private static final Options OPTIONS = Options.defaults()
            .withLevelZeroCompactionTrigger(4)
            .withLevelOneBytes(1000)
            .withLevelSizeMultiplier(10);

    private static FileMeta file(long number, String smallest, String largest, long size) {
        return new FileMeta(number, size,
                new InternalKey(smallest.getBytes(StandardCharsets.UTF_8), 1, ValueType.VALUE).encode(),
                new InternalKey(largest.getBytes(StandardCharsets.UTF_8), 1, ValueType.VALUE).encode());
    }

    private static Version version(Object... levelAndFile) throws CorruptionException {
        VersionEdit edit = new VersionEdit();
        for (int i = 0; i < levelAndFile.length; i += 2) {
            edit.addFile((Integer) levelAndFile[i], (FileMeta) levelAndFile[i + 1]);
        }
        return Version.EMPTY.apply(edit);
    }

    private static List<Long> numbers(List<FileMeta> files) {
        return files.stream().map(FileMeta::number).toList();
    }

    @Test
    void levelTargetsGrowByTheMultiplier() {
        assertEquals(1000, OPTIONS.maxBytesForLevel(1));
        assertEquals(10_000, OPTIONS.maxBytesForLevel(2));
        assertEquals(1_000_000, OPTIONS.maxBytesForLevel(4));
        assertEquals(10L << 20, Options.defaults().maxBytesForLevel(1));
        assertEquals(100L << 20, Options.defaults().maxBytesForLevel(2));
    }

    @Test
    void nothingIsPickedWhileEveryLevelIsWithinItsTarget() throws CorruptionException {
        CompactionPicker picker = new CompactionPicker(OPTIONS);
        assertNull(picker.pick(Version.EMPTY));
        assertNull(picker.pick(version(
                0, file(1, "a", "c", 10), 0, file(2, "b", "d", 10), 0, file(3, "a", "z", 10),
                1, file(4, "a", "m", 900))));
    }

    @Test
    void aFullLevelZeroMovesDownWholeWithTheOverlappingLevelOneFiles() throws CorruptionException {
        Version version = version(
                0, file(10, "c", "e", 10), 0, file(11, "d", "g", 10), 0, file(12, "f", "h", 10),
                0, file(13, "e", "f", 10),
                1, file(1, "a", "b", 100), 1, file(2, "c", "d", 100), 1, file(3, "h", "k", 100),
                1, file(4, "m", "p", 100));
        Compaction compaction = new CompactionPicker(OPTIONS).pick(version);
        assertEquals(0, compaction.level());
        assertEquals(List.of(10L, 11L, 12L, 13L), numbers(compaction.inputs()));
        assertEquals(List.of(2L, 3L), numbers(compaction.nextInputs()));
    }

    @Test
    void anOversizedLevelGivesUpOneFileAtATimeInKeyOrder() throws CorruptionException {
        Version version = version(
                1, file(1, "a", "c", 400), 1, file(2, "d", "f", 400), 1, file(3, "g", "i", 400),
                2, file(20, "b", "e", 10), 2, file(21, "h", "z", 10));
        CompactionPicker picker = new CompactionPicker(OPTIONS);
        Compaction first = picker.pick(version);
        assertEquals(1, first.level());
        assertEquals(List.of(1L), numbers(first.inputs()));
        assertEquals(List.of(20L), numbers(first.nextInputs()));
        picker.compacted(first);
        Compaction second = picker.pick(version);
        assertEquals(List.of(2L), numbers(second.inputs()));
        assertEquals(List.of(20L), numbers(second.nextInputs()));
        picker.compacted(second);
        assertEquals(List.of(3L), numbers(picker.pick(version).inputs()));
        picker.compacted(picker.pick(version));
        // Past the last file, it starts over from the beginning of the key space.
        assertEquals(List.of(1L), numbers(picker.pick(version).inputs()));
    }

    @Test
    void theMostUrgentLevelGoesFirst() throws CorruptionException {
        Version version = version(
                0, file(10, "a", "b", 1), 0, file(11, "a", "b", 1), 0, file(12, "a", "b", 1),
                0, file(13, "a", "b", 1),
                1, file(1, "c", "d", 3000));
        CompactionPicker picker = new CompactionPicker(OPTIONS);
        assertEquals(1.0, picker.score(version, 0));
        assertEquals(3.0, picker.score(version, 1));
        assertEquals(1, picker.pick(version).level());
    }

    @Test
    void theBottomLevelIsNeverPicked() throws CorruptionException {
        Version version = version(Version.LEVELS - 1, file(1, "a", "z", Long.MAX_VALUE / 2));
        assertNull(new CompactionPicker(OPTIONS).pick(version));
    }

    private static final long NOW = 1_000_000_000L;

    private static FileMeta dated(long number, String smallest, String largest, long created) {
        FileMeta file = file(number, smallest, largest, 10);
        return new FileMeta(number, 10, file.smallest(), file.largest(), created);
    }

    private static CompactionPicker agingPicker() {
        return new CompactionPicker(OPTIONS
                .withMaxFileAge(Duration.ofMillis(1000))
                .withClock(Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC)));
    }

    @Test
    void theOldestStaleDeeperFileIsRewrittenInPlace() throws CorruptionException {
        Version version = version(
                1, dated(1, "a", "c", NOW - 500), 1, dated(2, "d", "f", NOW - 3000),
                3, dated(3, "a", "z", NOW - 5000));
        Compaction compaction = agingPicker().pick(version);
        assertEquals(3, compaction.level());
        assertEquals(3, compaction.outputLevel());
        assertEquals(List.of(3L), numbers(compaction.inputs()));
        assertEquals(List.of(), numbers(compaction.nextInputs()));
    }

    @Test
    void aStaleLevelZeroFileMovesLevelZeroDown() throws CorruptionException {
        Version version = version(
                0, dated(10, "a", "c", NOW - 3000), 0, dated(11, "b", "d", NOW),
                1, dated(1, "c", "e", NOW), 1, dated(2, "x", "z", NOW));
        Compaction compaction = agingPicker().pick(version);
        assertEquals(0, compaction.level());
        assertEquals(1, compaction.outputLevel());
        assertEquals(List.of(10L, 11L), numbers(compaction.inputs()));
        assertEquals(List.of(1L), numbers(compaction.nextInputs()));
    }

    @Test
    void freshFilesOrNoMaximumAgeMeanNothingToDo() throws CorruptionException {
        Version version = version(1, dated(1, "a", "c", NOW - 999), 2, dated(2, "a", "c", 0));
        assertNull(new CompactionPicker(OPTIONS).pick(version));
        Version fresh = version(1, dated(1, "a", "c", NOW - 999));
        assertNull(agingPicker().pick(fresh));
    }
}
