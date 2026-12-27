package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.Bytes;
import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * An immutable set of table files, by level. A reader holds one version for its whole operation, so files can be
 * added or replaced without disturbing it.
 *
 * <p>Level 0 is ordered by file number, newest last: its files may overlap, and a newer file wins. Deeper levels
 * are ordered by smallest key and never overlap.
 */
public final class Version {

    public static final int LEVELS = 7;

    public static final Version EMPTY = new Version(emptyLevels());

    private final List<List<FileMeta>> levels;

    private Version(List<List<FileMeta>> levels) {
        this.levels = levels;
    }

    public List<FileMeta> files(int level) {
        return levels.get(level);
    }

    public int fileCount() {
        int count = 0;
        for (List<FileMeta> level : levels) {
            count += level.size();
        }
        return count;
    }

    public long bytes(int level) {
        long bytes = 0;
        for (FileMeta file : levels.get(level)) {
            bytes += file.size();
        }
        return bytes;
    }

    /** The files in {@code level} whose user-key range meets {@code [smallestUserKey, largestUserKey]}. */
    public List<FileMeta> overlapping(int level, byte[] smallestUserKey, byte[] largestUserKey) {
        List<FileMeta> result = new ArrayList<>();
        for (FileMeta file : levels.get(level)) {
            if (Bytes.compare(InternalKey.userKeyOf(file.largest()), smallestUserKey) >= 0
                    && Bytes.compare(InternalKey.userKeyOf(file.smallest()), largestUserKey) <= 0) {
                result.add(file);
            }
        }
        return result;
    }

    /** This version with {@code edit} applied. */
    public Version apply(VersionEdit edit) throws CorruptionException {
        List<List<FileMeta>> next = new ArrayList<>(LEVELS);
        for (List<FileMeta> level : levels) {
            next.add(new ArrayList<>(level));
        }
        for (long[] deleted : edit.deletedFiles()) {
            boolean removed = next.get((int) deleted[0]).removeIf(f -> f.number() == deleted[1]);
            if (!removed) {
                throw new CorruptionException("edit deletes " + FileNames.table(deleted[1]) + " from level "
                        + deleted[0] + ", which does not hold it");
            }
        }
        for (VersionEdit.LevelFile added : edit.newFiles()) {
            next.get(added.level()).add(added.file());
        }
        next.get(0).sort(Comparator.comparingLong(FileMeta::number));
        for (int level = 1; level < LEVELS; level++) {
            next.get(level).sort((a, b) -> InternalKey.compareEncoded(a.smallest(), b.smallest()));
        }
        for (int level = 0; level < LEVELS; level++) {
            next.set(level, Collections.unmodifiableList(next.get(level)));
        }
        return new Version(Collections.unmodifiableList(next));
    }

    private static List<List<FileMeta>> emptyLevels() {
        List<List<FileMeta>> levels = new ArrayList<>(LEVELS);
        for (int i = 0; i < LEVELS; i++) {
            levels.add(List.of());
        }
        return Collections.unmodifiableList(levels);
    }
}
