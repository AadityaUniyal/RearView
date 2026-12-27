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
 * In both cases the overlapping files of the next level join the compaction. The bottom level is never picked.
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
            return null;
        }
        List<FileMeta> inputs = best == 0 ? version.files(0) : List.of(nextFileAfterPointer(version, best));
        byte[] smallest = null;
        byte[] largest = null;
        for (FileMeta file : inputs) {
            byte[] low = InternalKey.userKeyOf(file.smallest());
            byte[] high = InternalKey.userKeyOf(file.largest());
            smallest = smallest == null || Bytes.compare(low, smallest) < 0 ? low : smallest;
            largest = largest == null || Bytes.compare(high, largest) > 0 ? high : largest;
        }
        return new Compaction(best, inputs, version.overlapping(best + 1, smallest, largest));
    }

    /** Records that {@code compaction} ran, so the next pick from its level moves on through the key space. */
    public void compacted(Compaction compaction) {
        if (compaction.level() > 0) {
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
