package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.internal.FileMeta;
import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.LogReader;
import io.github.aadityauniyal.sediment.internal.LogWriter;
import io.github.aadityauniyal.sediment.internal.Lookup;
import io.github.aadityauniyal.sediment.internal.Memtable;
import io.github.aadityauniyal.sediment.internal.TableCache;
import io.github.aadityauniyal.sediment.internal.Version;
import io.github.aadityauniyal.sediment.internal.VersionSet;
import io.github.aadityauniyal.sediment.storage.DiskStorage;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * A Sediment database: an ordered map from byte-array keys to byte-array values.
 *
 * <p>Writes go to the write-ahead log first and then to the memtable. Reads look in the memtable, then the
 * immutable memtable being flushed, then the table files, newest first; the first source that knows the key
 * answers. Writers are serialised by one lock; reads take no lock and work from one consistent {@link ReadState}.
 * Every write gets a sequence number, and a read sees exactly the writes up to the last published sequence, so
 * the operations of a batch become visible together.
 *
 * <p>Once a write to the log fails, the log may end in an unknown state, so the database refuses further writes
 * and must be reopened.
 */
public final class Sediment implements Closeable {

    private final Storage storage;
    private final Options options;
    private final Object writeLock = new Object();
    private final TableCache tables;

    private Closeable dbLock;
    private VersionSet versions;
    private LogWriter log;
    private RecoveryReport recovery;
    private volatile ReadState state;
    private volatile long lastSequence;
    private volatile boolean closed;
    private IOException writeFailure;

    private Sediment(Storage storage, Options options) {
        this.storage = storage;
        this.options = options;
        this.tables = new TableCache(storage);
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
        for (String name : storage.list()) {
            OptionalLong number = FileNames.parseAny(name);
            if (number.isPresent()) {
                // A file on disk may be newer than the manifest knows (created just before a crash).
                versions.markFileNumberUsed(number.getAsLong());
            }
            OptionalLong logNumber = FileNames.parseLog(name);
            if (logNumber.isPresent() && logNumber.getAsLong() >= versions.logNumber()) {
                logNumbers.add(logNumber.getAsLong());
            }
        }
        Collections.sort(logNumbers);
        Version version = versions.current();
        for (int level = 0; level < Version.LEVELS; level++) {
            for (FileMeta file : version.files(level)) {
                if (!storage.exists(FileNames.table(file.number()))) {
                    throw new CorruptionException(file + " is listed in the manifest but missing");
                }
            }
        }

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
        if (versions.manifestBytesDropped() > 0) {
            notes.add("manifest: torn final edit, " + versions.manifestBytesDropped() + " bytes dropped");
        }
        recovery = new RecoveryReport(logNumbers.size(), batches, dropped, notes);

        long logNumber = versions.newFileNumber();
        versions.writeSnapshot();
        log = new LogWriter(storage.create(FileNames.log(logNumber)));
        storage.syncDirectory();
        state = new ReadState(memtable, null, versions.current());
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
            long first = lastSequence + 1;
            long last = first + batch.count() - 1;
            if (last > InternalKey.MAX_SEQUENCE) {
                throw new IllegalStateException("sequence numbers exhausted");
            }
            try {
                log.add(batch.encode(first));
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
        Objects.requireNonNull(key, "key");
        checkOpen();
        long snapshot = lastSequence;
        ReadState current = state;
        Lookup lookup = current.memtable.get(key, snapshot);
        if (lookup.state() == Lookup.State.ABSENT && current.immutable != null) {
            lookup = current.immutable.get(key, snapshot);
        }
        if (lookup.state() == Lookup.State.ABSENT) {
            lookup = getFromTables(current.version, key, snapshot);
        }
        return lookup.state() == Lookup.State.FOUND ? lookup.value().clone() : null;
    }

    /** Level 0 newest file first, since its files overlap; then each deeper level, where at most one file can match. */
    private Lookup getFromTables(Version version, byte[] key, long snapshot) throws IOException {
        List<FileMeta> levelZero = version.files(0);
        for (int i = levelZero.size() - 1; i >= 0; i--) {
            FileMeta file = levelZero.get(i);
            if (file.mayContainUserKey(key)) {
                Lookup lookup = tables.get(file.number()).get(key, snapshot);
                if (lookup.state() != Lookup.State.ABSENT) {
                    return lookup;
                }
            }
        }
        for (int level = 1; level < Version.LEVELS; level++) {
            for (FileMeta file : version.files(level)) {
                if (file.mayContainUserKey(key)) {
                    Lookup lookup = tables.get(file.number()).get(key, snapshot);
                    if (lookup.state() != Lookup.State.ABSENT) {
                        return lookup;
                    }
                    break;
                }
            }
        }
        return Lookup.ABSENT;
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

    /** Syncs the log, unless a write already failed, and releases the database. */
    @Override
    public void close() throws IOException {
        synchronized (writeLock) {
            if (closed) {
                return;
            }
            closed = true;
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

    private void releaseAfterFailedOpen() throws IOException {
        try {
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

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("database is closed");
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
