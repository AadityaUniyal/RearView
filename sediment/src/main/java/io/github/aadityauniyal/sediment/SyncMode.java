package io.github.aadityauniyal.sediment;

/** When the write-ahead log is fsynced. */
public enum SyncMode {

    /**
     * Before every write returns. A write that has returned survives a crash. Slowest: one fsync per batch.
     */
    EVERY_BATCH,

    /**
     * Only on {@link Sediment#sync()} and {@link Sediment#close()}. A crash can lose writes made since the last
     * sync, but what survives is always a prefix of the writes in order, never a mix.
     */
    NONE
}
