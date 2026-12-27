package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.Bytes;
import java.util.ArrayList;
import java.util.List;

/**
 * One unit of compaction work: files from {@code level}, and the files of {@code level + 1} that overlap them.
 * Their merged contents replace them all in {@code level + 1}. A rewrite in place instead takes one file of
 * level 1 or deeper and puts its rewritten contents back in the same level.
 */
public final class Compaction {

    private final int level;
    private final List<FileMeta> inputs;
    private final List<FileMeta> nextInputs;
    private final int outputLevel;

    public Compaction(int level, List<FileMeta> inputs, List<FileMeta> nextInputs) {
        this(level, inputs, nextInputs, level + 1);
        if (level >= Version.LEVELS - 1) {
            throw new IllegalArgumentException("cannot compact the bottom level into a deeper one");
        }
    }

    private Compaction(int level, List<FileMeta> inputs, List<FileMeta> nextInputs, int outputLevel) {
        if (level < 0 || level >= Version.LEVELS) {
            throw new IllegalArgumentException("no level " + level);
        }
        if (inputs.isEmpty()) {
            throw new IllegalArgumentException("a compaction needs at least one input file");
        }
        this.level = level;
        this.inputs = List.copyOf(inputs);
        this.nextInputs = List.copyOf(nextInputs);
        this.outputLevel = outputLevel;
    }

    /**
     * Rewrites one file in its own level. Not for level 0, where a rewritten file would get a newer number and so
     * wrongly appear newer than the other level-0 files.
     */
    public static Compaction inPlace(int level, FileMeta file) {
        if (level < 1) {
            throw new IllegalArgumentException("level-0 files cannot be rewritten in place");
        }
        return new Compaction(level, List.of(file), List.of(), level);
    }

    public int level() {
        return level;
    }

    public int outputLevel() {
        return outputLevel;
    }

    /** The files taken from {@link #level()}. */
    public List<FileMeta> inputs() {
        return inputs;
    }

    /** The files taken from {@link #outputLevel()}. */
    public List<FileMeta> nextInputs() {
        return nextInputs;
    }

    /**
     * Whether the compaction can move its one input file down a level without rewriting it: nothing in the next
     * level overlaps it.
     */
    public boolean isTrivialMove() {
        return outputLevel != level && inputs.size() == 1 && nextInputs.isEmpty();
    }

    public List<FileMeta> allInputs() {
        List<FileMeta> all = new ArrayList<>(inputs);
        all.addAll(nextInputs);
        return all;
    }

    /** The smallest user key of any input. */
    public byte[] smallestUserKey() {
        byte[] smallest = null;
        for (FileMeta file : allInputs()) {
            byte[] key = InternalKey.userKeyOf(file.smallest());
            if (smallest == null || Bytes.compare(key, smallest) < 0) {
                smallest = key;
            }
        }
        return smallest;
    }

    /** The largest user key of any input. */
    public byte[] largestUserKey() {
        byte[] largest = null;
        for (FileMeta file : allInputs()) {
            byte[] key = InternalKey.userKeyOf(file.largest());
            if (largest == null || Bytes.compare(key, largest) > 0) {
                largest = key;
            }
        }
        return largest;
    }

    public long inputBytes() {
        long bytes = 0;
        for (FileMeta file : allInputs()) {
            bytes += file.size();
        }
        return bytes;
    }

    @Override
    public String toString() {
        return outputLevel == level
                ? "rewrite in level " + level + " " + inputs
                : "level " + level + " " + inputs + " + level " + outputLevel + " " + nextInputs;
    }
}
