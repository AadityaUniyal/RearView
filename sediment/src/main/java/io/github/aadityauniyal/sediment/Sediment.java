package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.internal.BlockCache;
import io.github.aadityauniyal.sediment.internal.Compaction;
import io.github.aadityauniyal.sediment.internal.CompactionPicker;
import io.github.aadityauniyal.sediment.internal.Compactor;
import io.github.aadityauniyal.sediment.internal.FileMeta;
import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.KvIterator;
import io.github.aadityauniyal.sediment.internal.LogReader;
import io.github.aadityauniyal.sediment.internal.LogWriter;
import io.github.aadityauniyal.sediment.internal.Lookup;
import io.github.aadityauniyal.sediment.internal.Memtable;
import io.github.aadityauniyal.sediment.internal.MergingIterator;
import io.github.aadityauniyal.sediment.internal.Table;
import io.github.aadityauniyal.sediment.internal.TableBuilder;
import io.github.aadityauniyal.sediment.internal.TableCache;
import io.github.aadityauniyal.sediment.internal.Version;
import io.github.aadityauniyal.sediment.internal.VersionEdit;
import io.github.aadityauniyal.sediment.internal.VersionSet;
import io.github.aadityauniyal.sediment.internal.VisibleIterator;
import io.github.aadityauniyal.sediment.storage.DiskStorage;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.Storage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A Sediment database: an ordered map from byte-array keys to byte-array values.
 *
 * <p>Writes go to the write-ahead log first and then to the memtable. Reads look in the memtable, then the
 * immutable memtable being flushed, then the table files, newest first; the first source that knows the key
 * answers. Writers are serialised by one lock; reads take no lock and work from one consistent {@link ReadState}.
 * Every write gets a sequence number, and a read sees exactly the writes up to the last published sequence, so
 * the operations of a batch become visible together.
 *
 * <p>When the memtable passes {@link Options#memtableBytes()}, it is frozen, writes move to a new log, and the
 * frozen memtable is written to a level-0 table, on a background thread unless the options say otherwise.
 *
 * <p>Once a write to the log fails, the log may end in an unknown state, so the database refuses further writes
 * and must be reopened. A failed flush has the same effect.
 */
public final class Sediment implements Closeable {

    private final Storage storage;
    private final Options options;
    private final Object writeLock = new Object();
    private final TableCache tables;
    private final Set<Snapshot> liveSnapshots = ConcurrentHashMap.newKeySet();
    /** Runs flushes and compactions one at a time; {@code null} when they run in the writing thread. */
    private final ExecutorService background;
    private final CompactionPicker picker;

    /** Guards the two fields below, and makes reading the state and pinning its version one step. */
    private final Object readers = new Object();
    /** Versions held by reads in progress and open cursors, with how many hold each. */
    private final Map<Version, Integer> pinned = new IdentityHashMap<>();
    /** Table files compaction replaced that a pinned version may still name. */
    private final Set<Long> obsoleteTables = new HashSet<>();

    private Closeable dbLock;
    private VersionSet versions;
    private Compactor compactor;
    private LogWriter log;
    private RecoveryReport recovery;
    private volatile ReadState state;
    private volatile long lastSequence;
    private volatile boolean closed;
    private IOException writeFailure;
    /** Engine counters for {@link #stats()}: the first two under the write lock, the rest from any thread. */
    private long userBytesWritten;
    private long logBytesWritten;
    private final AtomicLong flushBytesWritten = new AtomicLong();
    private final AtomicLong compactionBytesRead = new AtomicLong();
    private final AtomicLong compactionBytesWritten = new AtomicLong();
    private final AtomicLong flushes = new AtomicLong();
    private final AtomicLong compactions = new AtomicLong();
    private final AtomicLong tableProbes = new AtomicLong();
    private final AtomicLong filterSkips = new AtomicLong();
    private final BlockCache blockCache;
    /** Write stalls so far, under the write lock: delayed writes, waits for a flush, for compaction, time spent. */
    private long writesDelayed;
    private long waitsForFlush;
    private long waitsForCompaction;
    private long stallNanos;
    /** Set by a failed flush or compaction, under the write lock. */
    private Exception backgroundError;

    private Sediment(Storage storage, Options options) {
        this.storage = storage;
        this.options = options;
        this.blockCache = new BlockCache(options.blockCacheBytes());
        this.tables = new TableCache(storage, blockCache);
        this.background = options.backgroundWork()
                ? Executors.newSingleThreadExecutor(task -> {
                    Thread thread = new Thread(task, "sediment-background");
                    thread.setDaemon(true);
                    return thread;
                })
                : null;
        this.picker = new CompactionPicker(options);
    }

    public static Sediment open(Path directory, Options options) throws IOException {
        return open(new DiskStorage(directory), options);
    }

    /**
     * Opens the database in {@code storage}, creating it if empty.
     *
     * @throws IOException if another process or handle already has it open, or recovery fails
     */
    public static Sediment open(Storage storage, Options options) throws IOException {
        Objects.requireNonNull(options, "options");
        if (options.levelZeroSlowdownTrigger() < options.levelZeroCompactionTrigger()
                || options.levelZeroStopTrigger() < options.levelZeroSlowdownTrigger()) {
            throw new IllegalArgumentException("level-0 triggers must satisfy compaction <= slowdown <= stop");
        }
        Closeable lock = storage.lock(FileNames.LOCK);
        Sediment db = new Sediment(storage, options);
        try {
            db.dbLock = lock;
            db.start();
            return db;
        } catch (IOException | RuntimeException e) {
            try {
                db.releaseAfterFailedOpen();
            } finally {
                lock.close();
            }
            throw e;
        }
    }

    /**
     * Loads the manifest, replays the write-ahead logs it still needs, then starts a new manifest and a new log.
     *
     * <p>Old logs are never appended to, so a torn tail can stay where it is. Each replayed log is fsynced before
     * the new log takes writes: otherwise a crash could keep the new log while losing the unsynced end of an old
     * one, and the database would reopen with a gap in its history.
     */
    private void start() throws IOException {
        versions = VersionSet.exists(storage) ? VersionSet.recover(storage) : VersionSet.empty(storage);
        List<Long> logNumbers = new ArrayList<>();
        List<String> obsoleteLogs = new ArrayList<>();
        for (String name : storage.list()) {
            OptionalLong number = FileNames.parseAny(name);
            if (number.isPresent()) {
                // A file on disk may be newer than the manifest knows (created just before a crash).
                versions.markFileNumberUsed(number.getAsLong());
            }
            OptionalLong logNumber = FileNames.parseLog(name);
            if (logNumber.isPresent()) {
                if (logNumber.getAsLong() >= versions.logNumber()) {
                    logNumbers.add(logNumber.getAsLong());
                } else {
                    // Flushed before a crash that came between the manifest edit and the delete.
                    obsoleteLogs.add(name);
                }
            }
        }
        Collections.sort(logNumbers);
        Version version = versions.current();
        Set<Long> listed = new HashSet<>();
        for (int level = 0; level < Version.LEVELS; level++) {
            for (FileMeta file : version.files(level)) {
                listed.add(file.number());
                if (!storage.exists(FileNames.table(file.number()))) {
                    throw new CorruptionException(file + " is listed in the manifest but missing");
                }
            }
        }
        List<Long> orphanTables = new ArrayList<>();
        for (String name : storage.list()) {
            OptionalLong tableNumber = FileNames.parseTable(name);
            if (tableNumber.isPresent() && !listed.contains(tableNumber.getAsLong())) {
                orphanTables.add(tableNumber.getAsLong());
            }
        }
        Collections.sort(orphanTables);

        Memtable memtable = new Memtable();
        lastSequence = versions.lastSequence();
        long batches = 0;
        long dropped = 0;
        List<String> notes = new ArrayList<>();
        for (long number : logNumbers) {
            String name = FileNames.log(number);
            try (ReadableFile file = storage.open(name)) {
                LogReader reader = new LogReader(file);
                for (byte[] record = reader.next(); record != null; record = reader.next()) {
                    WriteBatch.Decoded decoded = WriteBatch.decode(record);
                    if (decoded.sequence != lastSequence + 1) {
                        throw new CorruptionException(name + ": batch at sequence " + decoded.sequence
                                + " does not follow " + lastSequence);
                    }
                    lastSequence = apply(memtable, decoded.batch, decoded.sequence);
                    batches++;
                }
                if (reader.stopReason() != null) {
                    dropped += reader.droppedBytes();
                    notes.add(name + ": " + reader.stopReason() + ", " + reader.droppedBytes() + " bytes dropped");
                }
            }
            storage.syncFile(name);
        }
        // With a clean manifest, an unlisted table is the output of a flush or compaction that never got recorded,
        // or the input of a compaction that did: its data is in the logs or in listed tables either way. If the
        // manifest lost its last edit, keep such files, so that what happened can still be inspected.
        boolean deleteOrphans = versions.manifestBytesDropped() == 0;
        for (long number : orphanTables) {
            notes.add(FileNames.table(number) + ": not listed in the manifest; "
                    + (deleteOrphans ? "deleted" : "kept, never read"));
        }
        if (versions.manifestBytesDropped() > 0) {
            notes.add("manifest: torn final edit, " + versions.manifestBytesDropped() + " bytes dropped");
        }
        recovery = new RecoveryReport(logNumbers.size(), batches, dropped, orphanTables, notes);

        long logNumber = versions.newFileNumber();
        versions.writeSnapshot();
        log = new LogWriter(storage.create(FileNames.log(logNumber)));
        storage.syncDirectory();
        state = new ReadState(memtable, null, versions.current());
        for (String name : obsoleteLogs) {
            storage.delete(name);
        }
        if (deleteOrphans) {
            for (long number : orphanTables) {
                storage.delete(FileNames.table(number));
            }
        }
        compactor = new Compactor(storage, versions, tables, options, options.dropsTombstonesEarly());
        if (background == null) {
            runCompactions();
        } else {
            background.execute(this::runCompactions);
        }
    }

    /** What opening the database replayed and what it had to drop. */
    public RecoveryReport recoveryReport() {
        return recovery;
    }

    public void put(byte[] key, byte[] value) throws IOException {
        write(new WriteBatch().put(key, value));
    }

    public void delete(byte[] key) throws IOException {
        write(new WriteBatch().delete(key));
    }

    /** Applies every operation in {@code batch}, or none of them. */
    public void write(WriteBatch batch) throws IOException {
        Objects.requireNonNull(batch, "batch");
        synchronized (writeLock) {
            checkWritable();
            if (batch.isEmpty()) {
                return;
            }
            makeRoomForWrite();
            long first = lastSequence + 1;
            long last = first + batch.count() - 1;
            if (last > InternalKey.MAX_SEQUENCE) {
                throw new IllegalStateException("sequence numbers exhausted");
            }
            try {
                long logSizeBefore = log.size();
                log.add(batch.encode(first));
                logBytesWritten += log.size() - logSizeBefore;
                for (WriteBatch.Op op : batch.ops()) {
                    userBytesWritten += op.key.length + (op.value == null ? 0 : op.value.length);
                }
                if (options.syncMode() == SyncMode.EVERY_BATCH) {
                    log.sync();
                }
            } catch (IOException e) {
                writeFailure = e;
                throw e;
            }
            lastSequence = apply(state.memtable, batch, first);
        }
    }

    /**
     * Freezes a full memtable and starts its flush. Called with the write lock held. When writes outpace the
     * background work, this is where they are held back:
     * <ul>
     *   <li>with level 0 at its slowdown trigger, each write waits about a millisecond, once;</li>
     *   <li>if the previous memtable is still being flushed, the write waits for it, keeping memory bounded;</li>
     *   <li>with level 0 at its stop trigger, the write waits for compaction, keeping reads bounded.</li>
     * </ul>
     */
    private void makeRoomForWrite() throws IOException {
        boolean mayDelay = true;
        while (true) {
            checkWritable();
            if (backgroundError != null) {
                throw new IOException("a background flush or compaction failed; reopen the database",
                        backgroundError);
            }
            ReadState current = state;
            int levelZeroFiles = current.version.files(0).size();
            if (mayDelay && levelZeroFiles >= options.levelZeroSlowdownTrigger()) {
                mayDelay = false;
                writesDelayed++;
                stall(1);
                continue;
            }
            if (current.memtable.approximateBytes() < options.memtableBytes()) {
                return;
            }
            if (current.immutable != null) {
                waitsForFlush++;
                stall(0);
                continue;
            }
            if (levelZeroFiles >= options.levelZeroStopTrigger()) {
                waitsForCompaction++;
                stall(0);
                continue;
            }
            // Sync the old log before writes move to the new one. Otherwise, in SyncMode.NONE, a crash could keep
            // synced writes in the new log while losing older unsynced ones: a gap in history.
            long newLogNumber = versions.newFileNumber();
            LogWriter newLog;
            try {
                log.sync();
                newLog = new LogWriter(storage.create(FileNames.log(newLogNumber)));
                storage.syncDirectory();
            } catch (IOException e) {
                writeFailure = e;
                throw e;
            }
            log.close();
            log = newLog;
            Memtable frozen = current.memtable;
            state = new ReadState(new Memtable(), frozen, current.version);
            long frozenLastSequence = lastSequence;
            if (background == null) {
                flush(frozen, newLogNumber, frozenLastSequence);
            } else {
                background.execute(() -> flush(frozen, newLogNumber, frozenLastSequence));
            }
        }
    }

    /**
     * Writes a frozen memtable to a level-0 table, records it in the manifest together with the first log still
     * needed, then drops the frozen memtable from the read path. Until the manifest edit is durable, the data is
     * still in the old log, so a crash at any point loses nothing.
     */
    private void flush(Memtable frozen, long firstLogStillNeeded, long frozenLastSequence) {
        try {
            VersionEdit edit = new VersionEdit()
                    .setLogNumber(firstLogStillNeeded)
                    .setLastSequence(frozenLastSequence);
            FileMeta table = writeLevelZeroTable(frozen);
            if (table != null) {
                edit.addFile(0, table);
                flushBytesWritten.addAndGet(table.size());
            }
            flushes.incrementAndGet();
            versions.logAndApply(edit);
            synchronized (writeLock) {
                state = new ReadState(state.memtable, null, versions.current());
                writeLock.notifyAll();
            }
            // The manifest edit is durable, so the logs before the new one are no longer needed. Deleting is
            // not synced: a log that comes back after a crash is older than the manifest's log number and is
            // deleted again at open.
            deleteLogsBelow(firstLogStillNeeded);
        } catch (IOException | RuntimeException e) {
            failBackgroundWork(e);
            return;
        }
        runCompactions();
    }

    /**
     * Compacts until no level needs it, the database is closing, or something fails. Runs on the background
     * thread, or in the writing thread without one; either way never alongside a flush, so the version changes
     * one step at a time.
     *
     * <p>A frozen memtable waiting to be flushed goes first: its flush is queued behind this task, so the loop
     * stops between compactions and lets it run; the flush starts compactions again when done. Otherwise writers
     * would wait for a whole chain of compactions just to get a fresh memtable.
     */
    private void runCompactions() {
        try {
            while (!closed) {
                if (background != null && state.immutable != null) {
                    return;
                }
                Version version = versions.current();
                Compaction compaction = picker.pick(version);
                if (compaction == null) {
                    return;
                }
                long oldest;
                long newestSnapshot;
                synchronized (readers) {
                    oldest = oldestSequenceInUse();
                    newestSnapshot = newestSnapshotSequence();
                }
                VersionEdit edit = compactor.run(compaction, version, oldest, newestSnapshot);
                picker.compacted(compaction);
                compactions.incrementAndGet();
                if (!compaction.isTrivialMove()) {
                    compactionBytesRead.addAndGet(compaction.inputBytes());
                    for (VersionEdit.LevelFile output : edit.newFiles()) {
                        compactionBytesWritten.addAndGet(output.file().size());
                    }
                }
                synchronized (writeLock) {
                    state = new ReadState(state.memtable, state.immutable, versions.current());
                    writeLock.notifyAll();
                }
                retire(compaction.allInputs());
            }
        } catch (IOException | RuntimeException e) {
            failBackgroundWork(e);
        }
    }

    /**
     * The oldest sequence a reader may still read at: that of the oldest open snapshot, or the latest. A read in
     * progress needs nothing more: it took its sequence and pinned its version in one step, under the same lock.
     * Either it pinned a version from before this compaction, whose files the compaction leaves alone, or it
     * started after this call, with a sequence at least this new, because the last sequence only grows. A
     * snapshot is registered under the same lock, so none slips in between.
     */
    private long oldestSequenceInUse() {
        synchronized (readers) {
            long oldest = lastSequence;
            for (Snapshot snapshot : liveSnapshots) {
                oldest = Math.min(oldest, snapshot.sequence);
            }
            return oldest;
        }
    }

    /** The sequence of the newest open snapshot, or {@code -1} if none is open. */
    private long newestSnapshotSequence() {
        synchronized (readers) {
            long newest = -1;
            for (Snapshot snapshot : liveSnapshots) {
                newest = Math.max(newest, snapshot.sequence);
            }
            return newest;
        }
    }

    private void failBackgroundWork(Exception e) {
        synchronized (writeLock) {
            backgroundError = e;
            writeLock.notifyAll();
        }
    }

    /**
     * Marks files a compaction replaced for deletion, and deletes those no pinned version names. A file moved down
     * a level without being rewritten is still in use and is skipped.
     */
    private void retire(List<FileMeta> replaced) throws IOException {
        Version current = versions.current();
        List<Long> deletable;
        synchronized (readers) {
            for (FileMeta file : replaced) {
                if (!contains(current, file.number())) {
                    obsoleteTables.add(file.number());
                }
            }
            deletable = takeDeletableTables();
        }
        deleteTables(deletable);
    }

    /** Removes from the obsolete set, and returns, every file no pinned version names. Holds {@code readers}. */
    private List<Long> takeDeletableTables() {
        List<Long> deletable = new ArrayList<>();
        for (Long number : obsoleteTables) {
            boolean inUse = false;
            for (Version version : pinned.keySet()) {
                if (contains(version, number)) {
                    inUse = true;
                    break;
                }
            }
            if (!inUse) {
                deletable.add(number);
            }
        }
        obsoleteTables.removeAll(deletable);
        return deletable;
    }

    private void deleteTables(List<Long> numbers) throws IOException {
        for (long number : numbers) {
            tables.evict(number);
            storage.delete(FileNames.table(number));
        }
    }

    private static boolean contains(Version version, long number) {
        for (int level = 0; level < Version.LEVELS; level++) {
            for (FileMeta file : version.files(level)) {
                if (file.number() == number) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Chooses the sequence to read at and the state to read from, and pins the state's version so that compaction
     * cannot delete its files meanwhile. Both are taken in one step: see {@link #oldestSequenceInUse()}.
     *
     * @param snapshot the snapshot to read at, or {@code null} for the latest writes
     */
    private Pin pin(Snapshot snapshot) {
        long fixed = snapshot == null ? -1 : sequenceOf(snapshot);
        synchronized (readers) {
            // The sequence before the state: everything up to the sequence is then in the state.
            long sequence = snapshot == null ? lastSequence : fixed;
            ReadState current = state;
            pinned.merge(current.version, 1, Integer::sum);
            return new Pin(current, sequence);
        }
    }

    private record Pin(ReadState state, long sequence) {
    }

    void unpin(Version version) {
        List<Long> deletable;
        synchronized (readers) {
            pinned.compute(version, (v, count) -> count == 1 ? null : count - 1);
            deletable = obsoleteTables.isEmpty() ? List.of() : takeDeletableTables();
        }
        try {
            deleteTables(deletable);
        } catch (IOException e) {
            // The read itself succeeded. Nothing reads these files any more; any left behind are unlisted, and
            // the next open deletes them.
        }
    }

    private FileMeta writeLevelZeroTable(Memtable memtable) throws IOException {
        if (memtable.isEmpty()) {
            return null;
        }
        long number = versions.newFileNumber();
        TableBuilder.TableSummary summary;
        try (WritableFile file = storage.create(FileNames.table(number))) {
            TableBuilder builder = new TableBuilder(file, options.blockSize(), options.restartInterval(),
                    options.bloomBitsPerKey());
            for (Iterator<Map.Entry<InternalKey, byte[]>> it = memtable.iterator(); it.hasNext(); ) {
                Map.Entry<InternalKey, byte[]> entry = it.next();
                builder.add(entry.getKey().encode(), entry.getValue());
            }
            summary = builder.finish();
            file.sync();
        }
        storage.syncDirectory();
        return new FileMeta(number, summary.fileSize(), summary.smallest(), summary.largest(),
                options.clock().millis());
    }

    private void deleteLogsBelow(long number) throws IOException {
        for (String name : storage.list()) {
            OptionalLong logNumber = FileNames.parseLog(name);
            if (logNumber.isPresent() && logNumber.getAsLong() < number) {
                storage.delete(name);
            }
        }
    }

    /** Waits, releasing the write lock, for background work to change the state, or for {@code millis} if not 0. */
    private void stall(long millis) throws IOException {
        long start = System.nanoTime();
        try {
            writeLock.wait(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while writes were stalled");
        } finally {
            stallNanos += System.nanoTime() - start;
        }
    }

    /** Writes stopped so far until compaction emptied level 0 enough; for tests. */
    long waitsForCompaction() {
        synchronized (writeLock) {
            return waitsForCompaction;
        }
    }

    /** Writes delayed so far at the slowdown trigger; for tests. */
    long writesDelayed() {
        synchronized (writeLock) {
            return writesDelayed;
        }
    }

    private void awaitStateChange() throws IOException {
        try {
            writeLock.wait();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while waiting for a flush");
        }
    }

    /** Adds a batch to a memtable and returns its last sequence; publishing it makes the batch visible at once. */
    private static long apply(Memtable memtable, WriteBatch batch, long firstSequence) {
        long sequence = firstSequence;
        for (WriteBatch.Op op : batch.ops()) {
            memtable.add(sequence++, op.type, op.key, op.value);
        }
        return sequence - 1;
    }

    /** The current value for {@code key}, or {@code null} if it has none. */
    public byte[] get(byte[] key) throws IOException {
        checkOpen();
        return read(key, null);
    }

    /** The value {@code key} had when {@code snapshot} was taken, or {@code null} if it had none. */
    public byte[] get(byte[] key, Snapshot snapshot) throws IOException {
        checkOpen();
        Objects.requireNonNull(snapshot, "snapshot");
        return read(key, snapshot);
    }

    /** Takes a snapshot of the database as it is now. Close it when done. */
    public Snapshot snapshot() {
        checkOpen();
        synchronized (readers) {
            Snapshot snapshot = new Snapshot(this, lastSequence);
            liveSnapshots.add(snapshot);
            return snapshot;
        }
    }

    void release(Snapshot snapshot) {
        liveSnapshots.remove(snapshot);
    }

    /**
     * The entries with keys in {@code [from, to)}, as of now. A {@code null} bound means the range is open on that
     * side.
     */
    public Cursor scan(byte[] from, byte[] to) {
        checkOpen();
        return scanAt(from, to, null);
    }

    /** The entries with keys in {@code [from, to)}, as of {@code snapshot}. */
    public Cursor scan(byte[] from, byte[] to, Snapshot snapshot) {
        checkOpen();
        Objects.requireNonNull(snapshot, "snapshot");
        return scanAt(from, to, snapshot);
    }

    private Cursor scanAt(byte[] from, byte[] to, Snapshot snapshot) {
        Pin pin = pin(snapshot);
        ReadState current = pin.state();
        long sequence = pin.sequence();
        List<KvIterator> sources = new ArrayList<>();
        sources.add(current.memtable.kvIterator());
        if (current.immutable != null) {
            sources.add(current.immutable.kvIterator());
        }
        sources.add(new LazyTables(current.version));
        VisibleIterator entries = new VisibleIterator(new MergingIterator(sources), sequence);
        return new Cursor(this, entries, from == null ? null : from.clone(), to == null ? null : to.clone(),
                () -> unpin(current.version));
    }

    private long sequenceOf(Snapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.owner != this) {
            throw new IllegalArgumentException("snapshot belongs to another database");
        }
        if (snapshot.isReleased()) {
            throw new IllegalStateException("snapshot is closed");
        }
        return snapshot.sequence;
    }

    private byte[] read(byte[] key, Snapshot at) throws IOException {
        Objects.requireNonNull(key, "key");
        Pin pin = pin(at);
        ReadState current = pin.state();
        long snapshot = pin.sequence();
        try {
            Lookup lookup = current.memtable.get(key, snapshot);
            if (lookup.state() == Lookup.State.ABSENT && current.immutable != null) {
                lookup = current.immutable.get(key, snapshot);
            }
            if (lookup.state() == Lookup.State.ABSENT) {
                lookup = getFromTables(current.version, key, snapshot);
            }
            return lookup.state() == Lookup.State.FOUND ? lookup.value().clone() : null;
        } finally {
            unpin(current.version);
        }
    }

    /** Level 0 newest file first, since its files overlap; then each deeper level, where at most one file can match. */
    private Lookup getFromTables(Version version, byte[] key, long snapshot) throws IOException {
        List<FileMeta> levelZero = version.files(0);
        for (int i = levelZero.size() - 1; i >= 0; i--) {
            FileMeta file = levelZero.get(i);
            if (file.mayContainUserKey(key)) {
                Lookup lookup = probe(file, key, snapshot);
                if (lookup.state() != Lookup.State.ABSENT) {
                    return lookup;
                }
            }
        }
        for (int level = 1; level < Version.LEVELS; level++) {
            for (FileMeta file : version.files(level)) {
                if (file.mayContainUserKey(key)) {
                    Lookup lookup = probe(file, key, snapshot);
                    if (lookup.state() != Lookup.State.ABSENT) {
                        return lookup;
                    }
                    break;
                }
            }
        }
        return Lookup.ABSENT;
    }

    private Lookup probe(FileMeta file, byte[] key, long snapshot) throws IOException {
        tableProbes.incrementAndGet();
        Table table = tables.get(file.number());
        if (!table.mayContain(key)) {
            filterSkips.incrementAndGet();
            return Lookup.ABSENT;
        }
        return table.get(key, snapshot);
    }

    /** Sizes and counters describing the engine since it was opened. */
    public EngineStats stats() {
        checkOpen();
        Version version = state.version;
        List<Long> files = new ArrayList<>();
        List<Long> bytes = new ArrayList<>();
        for (int level = 0; level < Version.LEVELS; level++) {
            files.add((long) version.files(level).size());
            bytes.add(version.bytes(level));
        }
        synchronized (writeLock) {
            return new EngineStats(files, bytes, userBytesWritten, logBytesWritten, flushBytesWritten.get(),
                    compactionBytesRead.get(), compactionBytesWritten.get(), flushes.get(), compactions.get(),
                    writesDelayed, waitsForFlush, waitsForCompaction, stallNanos / 1_000_000, tableProbes.get(),
                    filterSkips.get(), blockCache.hits(), blockCache.misses(), blockCache.usedBytes(),
                    blockCache.capacity());
        }
    }

    /** Makes every write so far durable. Needed only with {@link SyncMode#NONE}. */
    public void sync() throws IOException {
        synchronized (writeLock) {
            checkWritable();
            try {
                log.sync();
            } catch (IOException e) {
                writeFailure = e;
                throw e;
            }
        }
    }

    /**
     * Lets a flush in progress finish, stops background work after the compaction in progress, syncs the log
     * unless a write already failed, and releases the database. Cursors still open stop working.
     */
    @Override
    public void close() throws IOException {
        synchronized (writeLock) {
            if (closed) {
                return;
            }
            closed = true;
            // A flush in progress still needs the manifest and the storage; let it finish.
            while (state.immutable != null && backgroundError == null) {
                awaitStateChange();
            }
        }
        try {
            // Outside the write lock: the background thread takes it to publish its last result.
            stopBackgroundWork();
        } finally {
            synchronized (writeLock) {
                try {
                    if (writeFailure == null) {
                        log.sync();
                    }
                } finally {
                    try {
                        log.close();
                        tables.close();
                        versions.close();
                    } finally {
                        dbLock.close();
                    }
                }
            }
        }
    }

    private void stopBackgroundWork() throws InterruptedIOException {
        if (background == null) {
            return;
        }
        background.shutdown();
        try {
            if (!background.awaitTermination(1, TimeUnit.MINUTES)) {
                throw new InterruptedIOException("background thread did not stop");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while stopping the background thread");
        }
    }

    /** Files per level of the current version; for tests and, later, metrics. */
    int[] filesPerLevel() {
        Version version = state.version;
        int[] counts = new int[Version.LEVELS];
        for (int level = 0; level < Version.LEVELS; level++) {
            counts[level] = version.files(level).size();
        }
        return counts;
    }

    /** The current version; for tests. */
    Version currentVersion() {
        return state.version;
    }

    private void releaseAfterFailedOpen() throws IOException {
        try {
            closed = true;
            stopBackgroundWork();
            tables.close();
        } finally {
            if (versions != null) {
                versions.close();
            }
        }
    }

    private void checkWritable() throws IOException {
        checkOpen();
        if (writeFailure != null) {
            throw new IOException("an earlier write failed; reopen the database", writeFailure);
        }
    }

    void checkOpen() {
        if (closed) {
            throw new IllegalStateException("database is closed");
        }
    }

    /**
     * The merge of every table in a version, opened on the first seek: creating a cursor then does no I/O, and
     * opening a table can fail, which only a movement method may report.
     */
    private final class LazyTables implements KvIterator {
        private final Version version;
        private KvIterator merged;

        LazyTables(Version version) {
            this.version = version;
        }

        private KvIterator merged() throws IOException {
            if (merged == null) {
                List<KvIterator> sources = new ArrayList<>();
                for (int level = 0; level < Version.LEVELS; level++) {
                    // Deeper levels could use one concatenating iterator each, since their files do not overlap.
                    for (FileMeta file : version.files(level)) {
                        sources.add(tables.get(file.number()).iterator());
                    }
                }
                merged = new MergingIterator(sources);
            }
            return merged;
        }

        @Override
        public boolean valid() {
            return merged != null && merged.valid();
        }

        @Override
        public void seekToFirst() throws IOException {
            merged().seekToFirst();
        }

        @Override
        public void seek(byte[] target) throws IOException {
            merged().seek(target);
        }

        @Override
        public void next() throws IOException {
            merged().next();
        }

        @Override
        public byte[] key() {
            return merged.key();
        }

        @Override
        public byte[] value() {
            return merged.value();
        }
    }

    /**
     * Everything a read needs, replaced as a whole so a reader never sees a half-finished change: the live
     * memtable, the memtable being flushed (if any) and the current set of tables.
     */
    private static final class ReadState {
        final Memtable memtable;
        final Memtable immutable;
        final Version version;

        ReadState(Memtable memtable, Memtable immutable, Version version) {
            this.memtable = memtable;
            this.immutable = immutable;
            this.version = version;
        }
    }
}
