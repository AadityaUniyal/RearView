package io.github.aadityauniyal.sediment;

import java.util.List;

/** What opening the database found in its write-ahead logs. */
public final class RecoveryReport {

    private final int logsReplayed;
    private final long batchesReplayed;
    private final long bytesDropped;
    private final List<String> notes;

    RecoveryReport(int logsReplayed, long batchesReplayed, long bytesDropped, List<String> notes) {
        this.logsReplayed = logsReplayed;
        this.batchesReplayed = batchesReplayed;
        this.bytesDropped = bytesDropped;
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

    /** One line per log that ended early, with where and why. */
    public List<String> notes() {
        return notes;
    }

    @Override
    public String toString() {
        return "replayed " + batchesReplayed + " batches from " + logsReplayed + " logs, dropped "
                + bytesDropped + " bytes" + (notes.isEmpty() ? "" : " " + notes);
    }
}
