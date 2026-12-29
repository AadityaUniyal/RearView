package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CompactionFilter;
import io.github.aadityauniyal.sediment.Options;
import io.github.aadityauniyal.sediment.storage.Storage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs a {@link Compaction}: merges its input files into new files in the output level, then records the swap
 * in the manifest in one edit. Until that edit is durable the inputs stay listed, so a crash at any point leaves
 * either the old files or the new ones in use, never a mix; unlisted outputs are removed at the next open.
 *
 * <p>Two kinds of entry are dropped on the way, given {@code oldestSequenceInUse}, the oldest sequence any
 * reader can still read at:
 * <ul>
 *   <li>a version of a key with a newer version at or below that sequence: every reader sees the newer one;</li>
 *   <li>a tombstone at or below that sequence, if no deeper level holds the key: there is nothing left for it to
 *       hide. A tombstone with older data below must stay, or that data would come back.</li>
 * </ul>
 * The application's {@link CompactionFilter} then sees each remaining value newer than every open snapshot. A
 * value it rejects is dropped when nothing deeper holds its key, and otherwise becomes a tombstone.
 *
 * <p>Output files are cut once they reach the target size, but never between two versions of one user key. In
 * levels 1 and deeper a user key must live in exactly one file, because a lookup stops at the first file whose
 * range holds the key.
 */
public final class Compactor {

    private final Storage storage;
    private final VersionSet versions;
    private final TableCache tables;
    private final Options options;
    private final boolean dropTombstonesEarly;

    public Compactor(Storage storage, VersionSet versions, TableCache tables, Options options) {
        this(storage, versions, tables, options, false);
    }

    /**
     * With {@code dropTombstonesEarly}, a planted bug for the negative-control tests: tombstones are dropped even
     * when a deeper level may hold their key.
     */
    public Compactor(Storage storage, VersionSet versions, TableCache tables, Options options,
            boolean dropTombstonesEarly) {
        this.storage = storage;
        this.versions = versions;
        this.tables = tables;
        this.options = options;
        this.dropTombstonesEarly = dropTombstonesEarly;
    }

    /**
     * Runs {@code compaction}, picked from {@code version}, and returns the edit it recorded. Versions newer than
     * {@code oldestSequenceInUse} are all kept; the filter only sees versions newer than
     * {@code newestSnapshotSequence} ({@code -1} with no snapshot open).
     */
    public VersionEdit run(Compaction compaction, Version version, long oldestSequenceInUse,
            long newestSnapshotSequence) throws IOException {
        VersionEdit edit = new VersionEdit();
        for (FileMeta file : compaction.inputs()) {
            edit.deleteFile(compaction.level(), file.number());
        }
        for (FileMeta file : compaction.nextInputs()) {
            edit.deleteFile(compaction.outputLevel(), file.number());
        }
        if (compaction.isTrivialMove()) {
            edit.addFile(compaction.outputLevel(), compaction.inputs().get(0));
        } else {
            for (FileMeta output : writeOutputs(compaction, version, oldestSequenceInUse, newestSnapshotSequence)) {
                edit.addFile(compaction.outputLevel(), output);
            }
        }
        versions.logAndApply(edit);
        return edit;
    }

    private List<FileMeta> writeOutputs(Compaction compaction, Version version, long oldestSequenceInUse,
            long newestSnapshotSequence) throws IOException {
        CompactionFilter filter = options.compactionFilter();
        List<KvIterator> sources = new ArrayList<>();
        for (FileMeta file : compaction.allInputs()) {
            sources.add(tables.get(file.number()).iterator(false));
        }
        KvIterator input = new MergingIterator(sources);
        List<FileMeta> outputs = new ArrayList<>();
        Output output = null;
        byte[] currentUserKey = null;
        // Sequence of the previous entry for the current user key; entries of one key come newest first.
        long newerSequence = Long.MAX_VALUE;
        try {
            for (input.seekToFirst(); input.valid(); input.next()) {
                byte[] key = input.key();
                boolean newUserKey = currentUserKey == null || !InternalKey.hasUserKey(key, currentUserKey);
                if (newUserKey) {
                    currentUserKey = InternalKey.userKeyOf(key);
                    newerSequence = Long.MAX_VALUE;
                    if (output != null && output.file.size() >= options.targetFileBytes()) {
                        outputs.add(output.finish());
                        output = null;
                    }
                }
                long sequence = InternalKey.sequenceOf(key);
                ValueType type = InternalKey.typeOf(key);
                boolean shadowed = newerSequence <= oldestSequenceInUse;
                newerSequence = sequence;
                if (shadowed) {
                    continue;
                }
                byte[] value = input.value();
                if (type == ValueType.VALUE && filter != null && sequence > newestSnapshotSequence
                        && filter.shouldDrop(currentUserKey, value)) {
                    // Older versions of this key in this compaction are now shadowed, as by a tombstone.
                    type = ValueType.DELETION;
                    key = new InternalKey(currentUserKey, sequence, ValueType.DELETION).encode();
                    value = new byte[0];
                }
                if (type == ValueType.DELETION && sequence <= oldestSequenceInUse
                        && (dropTombstonesEarly || isBaseLevelFor(currentUserKey, compaction.outputLevel(), version))) {
                    continue;
                }
                if (output == null) {
                    output = new Output(versions.newFileNumber());
                }
                output.builder.add(key, value);
            }
            if (output != null) {
                outputs.add(output.finish());
                output = null;
            }
        } finally {
            if (output != null) {
                output.file.close();
            }
        }
        storage.syncDirectory();
        return outputs;
    }

    /** Whether no level below {@code outputLevel} can hold {@code userKey}. */
    private static boolean isBaseLevelFor(byte[] userKey, int outputLevel, Version version) {
        for (int level = outputLevel + 1; level < Version.LEVELS; level++) {
            if (!version.overlapping(level, userKey, userKey).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** A table file being written. */
    private final class Output {
        final long number;
        final WritableFile file;
        final TableBuilder builder;

        Output(long number) throws IOException {
            this.number = number;
            this.file = storage.create(FileNames.table(number));
            this.builder = new TableBuilder(file, options.blockSize(), options.restartInterval(),
                    options.bloomBitsPerKey());
        }

        FileMeta finish() throws IOException {
            TableBuilder.TableSummary summary = builder.finish();
            file.sync();
            file.close();
            return new FileMeta(number, summary.fileSize(), summary.smallest(), summary.largest(),
                    options.clock().millis());
        }
    }
}
