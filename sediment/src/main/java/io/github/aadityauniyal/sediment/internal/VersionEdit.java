package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import java.util.ArrayList;
import java.util.List;

/**
 * One change to the database's set of files, as recorded in the manifest.
 *
 * <p>Encoding: a sequence of tagged fields, each a varint tag followed by its data. Unknown tags are corruption,
 * since a manifest is only ever read by the code that wrote it.
 */
public final class VersionEdit {

    private static final int LOG_NUMBER = 1;
    private static final int NEXT_FILE_NUMBER = 2;
    private static final int LAST_SEQUENCE = 3;
    private static final int NEW_FILE = 4;
    private static final int DELETED_FILE = 5;
    /** A new file with the time it was written; replaces {@link #NEW_FILE}, which is still read. */
    private static final int NEW_FILE_WITH_TIME = 6;

    private Long logNumber;
    private Long nextFileNumber;
    private Long lastSequence;
    private final List<LevelFile> newFiles = new ArrayList<>();
    private final List<long[]> deletedFiles = new ArrayList<>();

    /** Logs numbered below this are no longer needed: their data is in tables. */
    public VersionEdit setLogNumber(long number) {
        this.logNumber = number;
        return this;
    }

    public VersionEdit setNextFileNumber(long number) {
        this.nextFileNumber = number;
        return this;
    }

    /** Every write up to this sequence is in the tables. */
    public VersionEdit setLastSequence(long sequence) {
        this.lastSequence = sequence;
        return this;
    }

    public VersionEdit addFile(int level, FileMeta file) {
        newFiles.add(new LevelFile(level, file));
        return this;
    }

    public VersionEdit deleteFile(int level, long number) {
        deletedFiles.add(new long[] {level, number});
        return this;
    }

    public Long logNumber() {
        return logNumber;
    }

    public Long nextFileNumber() {
        return nextFileNumber;
    }

    public Long lastSequence() {
        return lastSequence;
    }

    public List<LevelFile> newFiles() {
        return newFiles;
    }

    /** Pairs of {@code {level, file number}}. */
    public List<long[]> deletedFiles() {
        return deletedFiles;
    }

    public byte[] encode() {
        ByteWriter writer = new ByteWriter();
        if (logNumber != null) {
            writer.writeVarint32(LOG_NUMBER).writeVarint64(logNumber);
        }
        if (nextFileNumber != null) {
            writer.writeVarint32(NEXT_FILE_NUMBER).writeVarint64(nextFileNumber);
        }
        if (lastSequence != null) {
            writer.writeVarint32(LAST_SEQUENCE).writeVarint64(lastSequence);
        }
        for (long[] deleted : deletedFiles) {
            writer.writeVarint32(DELETED_FILE).writeVarint32((int) deleted[0]).writeVarint64(deleted[1]);
        }
        for (LevelFile added : newFiles) {
            FileMeta file = added.file();
            writer.writeVarint32(NEW_FILE_WITH_TIME)
                    .writeVarint32(added.level())
                    .writeVarint64(file.number())
                    .writeVarint64(file.size())
                    .writeLengthPrefixed(file.smallest())
                    .writeLengthPrefixed(file.largest())
                    .writeVarint64(file.createdMillis());
        }
        return writer.toByteArray();
    }

    public static VersionEdit decode(byte[] bytes) throws CorruptionException {
        VersionEdit edit = new VersionEdit();
        ByteReader reader = new ByteReader(bytes);
        while (reader.hasRemaining()) {
            int tag = reader.readVarint32();
            switch (tag) {
                case LOG_NUMBER:
                    edit.logNumber = reader.readVarint64();
                    break;
                case NEXT_FILE_NUMBER:
                    edit.nextFileNumber = reader.readVarint64();
                    break;
                case LAST_SEQUENCE:
                    edit.lastSequence = reader.readVarint64();
                    break;
                case DELETED_FILE:
                    edit.deletedFiles.add(new long[] {level(reader), reader.readVarint64()});
                    break;
                case NEW_FILE:
                case NEW_FILE_WITH_TIME: {
                    int level = level(reader);
                    long number = reader.readVarint64();
                    long size = reader.readVarint64();
                    byte[] smallest = reader.readLengthPrefixed();
                    byte[] largest = reader.readLengthPrefixed();
                    if (smallest.length < 8 || largest.length < 8) {
                        throw new CorruptionException("file bounds are not internal keys");
                    }
                    long created = tag == NEW_FILE_WITH_TIME ? reader.readVarint64() : 0;
                    edit.newFiles.add(new LevelFile(level, new FileMeta(number, size, smallest, largest, created)));
                    break;
                }
                default:
                    throw new CorruptionException("unknown version edit tag " + tag);
            }
        }
        return edit;
    }

    private static int level(ByteReader reader) throws CorruptionException {
        int level = reader.readVarint32();
        if (level >= Version.LEVELS) {
            throw new CorruptionException("level " + level + " out of range");
        }
        return level;
    }

    /** A file and the level it belongs to. */
    public static final class LevelFile {
        private final int level;
        private final FileMeta file;

        public LevelFile(int level, FileMeta file) {
            this.level = level;
            this.file = file;
        }

        public int level() {
            return level;
        }

        public FileMeta file() {
            return file;
        }
    }
}
