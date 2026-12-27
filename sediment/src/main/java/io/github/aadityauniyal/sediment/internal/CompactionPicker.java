package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.Bytes;
import io.github.aadityauniyal.sediment.Options;
import java.util.ArrayList;
import java.util.List;

/**
 * Decides what to compact next.
 *
 * <p>Each level gets a score: level 0 its file count over the compaction trigger, since every level-0 file is a
 * separate place a read must look; deeper levels their size over their target. The level with the highest score
 * of at least 1 is compacted.
 *
 * <ul>
 *   <li>Level 0: all its files. They may overlap, and the newest version of a key must never move below an older
 *       one still in level 0, so they move down together.</li>
 *   <li>Deeper levels: one file, taken in key order after the last one compacted from that level, so that over
 *       time every part of the key space is compacted.</li>
 * </ul>
 * In both cases the overlapping files of the next level join the compaction. The bottom level is never picked
 * this way.
 *
 * <p>With {@link Options#maxFileAge()} set and no level over its target, the oldest file past that age is
 * rewritten: a deeper file in place, a level-0 file by compacting level 0. Without this, data in a level that
 * stays within its target, the bottom level above all, is never rewritten, so neither dropped versions nor the
 * compaction filter would ever reach it.
 */
public final class CompactionPicker {

    private final Options options;
    /** Per level, the largest user key compacted from it last time; {@code null} to start at the beginning. */
    private final byte[][] compactPointer = new byte[Version.LEVELS][];

    public CompactionPicker(Options options) {
        this.options = options;
    }

    /** How urgently {@code level} needs compacting; 1 or more means it should be compacted. */
    public double score(Version version, int level) {
        if (level == Version.LEVELS - 1) {
            return 0;
        }
        if (level == 0) {
            return (double) version.files(0).size() / options.levelZeroCompactionTrigger();
        }
        return (double) version.bytes(level) / options.maxBytesForLevel(level);
    }

    /** The compaction to run next, or {@code null} if no level needs one. */
    public Compaction pick(Version version) {
        int best = -1;
        double bestScore = 1;
        for (int level = 0; level < Version.LEVELS - 1; level++) {
            double score = score(version, level);
            if (score >= bestScore) {
                best = level;
                bestScore = score;
            }
        }
        if (best < 0) {
            return pickByAge(version);
        }
        if (best == 0) {
            return levelZeroCompaction(version);
        }
        return withOverlaps(version, best, List.of(nextFileAfterPointer(version, best)));
    }

    private Compaction pickByAge(Version version) {
        if (options.maxFileAge() == null) {
            return null;
        }
        long cutoff = options.clock().millis() - options.maxFileAge().toMillis();
        FileMeta oldest = null;
        int oldestLevel = -1;
        for (int level = 0; level < Version.LEVELS; level++) {
            for (FileMeta file : version.files(level)) {
                if (file.createdMillis() < cutoff && (oldest == null || file.createdMillis() < oldest.createdMillis())) {
                    oldest = file;
                    oldestLevel = level;
                }
            }
        }
        if (oldest == null) {
            return null;
        }
        if (oldestLevel > 0) {
            return Compaction.inPlace(oldestLevel, oldest);
        }
        return levelZeroCompaction(version);
    }

    private static Compaction levelZeroCompaction(Version version) {
        return withOverlaps(version, 0, version.files(0));
    }

    private static Compaction withOverlaps(Version version, int level, List<FileMeta> inputs) {
        byte[] smallest = null;
        byte[] largest = null;
        for (FileMeta file : inputs) {
            byte[] low = InternalKey.userKeyOf(file.smallest());
            byte[] high = InternalKey.userKeyOf(file.largest());
            smallest = smallest == null || Bytes.compare(low, smallest) < 0 ? low : smallest;
            largest = largest == null || Bytes.compare(high, largest) > 0 ? high : largest;
        }
        return new Compaction(level, inputs, version.overlapping(level + 1, smallest, largest));
    }

    /** Records that {@code compaction} ran, so the next pick from its level moves on through the key space. */
    public void compacted(Compaction compaction) {
        if (compaction.level() > 0 && compaction.outputLevel() != compaction.level()) {
            byte[] largest = null;
            for (FileMeta file : compaction.inputs()) {
                byte[] key = InternalKey.userKeyOf(file.largest());
                largest = largest == null || Bytes.compare(key, largest) > 0 ? key : largest;
            }
            compactPointer[compaction.level()] = largest;
        }
    }

    private FileMeta nextFileAfterPointer(Version version, int level) {
        List<FileMeta> files = new ArrayList<>(version.files(level));
        byte[] pointer = compactPointer[level];
        if (pointer != null) {
            for (FileMeta file : files) {
                if (Bytes.compare(InternalKey.userKeyOf(file.smallest()), pointer) > 0) {
                    return file;
                }
            }
        }
        return files.get(0);
    }
}
