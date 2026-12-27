package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.Bytes;
import java.util.ArrayList;
import java.util.List;

/**
 * One unit of compaction work: files from {@code level}, and the files of {@code level + 1} that overlap them.
 * Their merged contents replace them all in {@code level + 1}.
 */
public final class Compaction {

    private final int level;
    private final List<FileMeta> inputs;
    private final List<FileMeta> nextInputs;

    public Compaction(int level, List<FileMeta> inputs, List<FileMeta> nextInputs) {
        if (level < 0 || level >= Version.LEVELS - 1) {
            throw new IllegalArgumentException("cannot compact level " + level);
        }
        if (inputs.isEmpty()) {
            throw new IllegalArgumentException("a compaction needs at least one input file");
        }
        this.level = level;
        this.inputs = List.copyOf(inputs);
        this.nextInputs = List.copyOf(nextInputs);
    }

    public int level() {
        return level;
    }

    public int outputLevel() {
        return level + 1;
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
        return inputs.size() == 1 && nextInputs.isEmpty();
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
        return "level " + level + " " + inputs + " + level " + outputLevel() + " " + nextInputs;
    }
}
