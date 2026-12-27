package io.github.aadityauniyal.sediment;

/**
 * Lets the application drop entries while compaction rewrites them, for example data past its retention period.
 * Expiry then costs no extra reads or writes: it happens while the data is being rewritten anyway.
 *
 * <p>The filter sees the newest version of a key, and only when no open snapshot can see that version, so a
 * snapshot's view never changes. (A snapshot taken while a compaction runs may still see a filtered entry
 * disappear, as a read of the latest data would.) A dropped value is gone for good: if an older version of the key
 * may lie in a deeper level, compaction writes a tombstone in its place so the older version stays hidden.
 *
 * <p>When a key is filtered is not predictable: an entry is filtered only when a compaction happens to rewrite it.
 * Calls come from the background thread, one at a time. The filter must not call back into the database.
 */
@FunctionalInterface
public interface CompactionFilter {

    /** Whether the entry with this key and value should be removed. */
    boolean shouldDrop(byte[] key, byte[] value);
}
