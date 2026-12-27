package io.github.aadityauniyal.sediment;

import java.util.Objects;

/** Settings for opening a database. Immutable: each {@code with...} method returns a changed copy. */
public final class Options {

    private final SyncMode syncMode;

    private Options(SyncMode syncMode) {
        this.syncMode = syncMode;
    }

    /** Every write is synced before it returns. */
    public static Options defaults() {
        return new Options(SyncMode.EVERY_BATCH);
    }

    public Options withSyncMode(SyncMode mode) {
        return new Options(Objects.requireNonNull(mode, "mode"));
    }

    public SyncMode syncMode() {
        return syncMode;
    }
}
