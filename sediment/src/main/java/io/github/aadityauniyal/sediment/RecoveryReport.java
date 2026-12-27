package io.github.aadityauniyal.sediment;

import java.util.List;

/** What opening the database found in its write-ahead logs and its directory. */
public final class RecoveryReport {

    private final int logsReplayed;
    private final long batchesReplayed;
    private final long bytesDropped;
    private final List<Long> orphanTables;
    private final List<String> notes;

    RecoveryReport(int logsReplayed, long batchesReplayed, long bytesDropped, List<Long> orphanTables,
            List<String> notes) {
        this.logsReplayed = logsReplayed;
        this.batchesReplayed = batchesReplayed;
        this.bytesDropped = bytesDropped;
        this.orphanTables = List.copyOf(orphanTables);
        this.notes = List.copyOf(notes);
    }

    public int logsReplayed() {
        return logsReplayed;
    }

    public long batchesReplayed() {
        return batchesReplayed;
    }

    /** Bytes ignored at the end of logs because they were torn or damaged. */
    public long bytesDropped() {
        return bytesDropped;
    }

    /**
     * Numbers of table files on disk that the manifest does not list, ascending. A flush interrupted between
     * writing its table and recording it leaves one behind; its data is still in the logs. Such files are never
     * read, and are kept rather than deleted so that what happened can still be inspected.
     */
    public List<Long> orphanTables() {
        return orphanTables;
    }

    /** One line per log that ended early, per orphan table and per torn manifest edit, with where and why. */
    public List<String> notes() {
        return notes;
    }

    @Override
    public String toString() {
        return "replayed " + batchesReplayed + " batches from " + logsReplayed + " logs, dropped "
                + bytesDropped + " bytes" + (notes.isEmpty() ? "" : " " + notes);
    }
}
