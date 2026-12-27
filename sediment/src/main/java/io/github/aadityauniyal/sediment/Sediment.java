package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.LogReader;
import io.github.aadityauniyal.sediment.internal.LogWriter;
import io.github.aadityauniyal.sediment.internal.Lookup;
import io.github.aadityauniyal.sediment.internal.Memtable;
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

/**
 * A Sediment database: an ordered map from byte-array keys to byte-array values.
 *
 * <p>Writes go to the write-ahead log first and then to the memtable. Writers are serialised by one lock; reads
 * take no lock. Every write gets a sequence number, and a read sees exactly the writes up to the last published
 * sequence, so the operations of a batch become visible together.
 *
 * <p>Once a write to the log fails, the log may end in an unknown state, so the database refuses further writes
 * and must be reopened.
 */
public final class Sediment implements Closeable {

    private final Storage storage;
    private final Options options;
    private final Object writeLock = new Object();
    private final Memtable memtable = new Memtable();

    private Closeable dbLock;
    private LogWriter log;
    private RecoveryReport recovery;
    private volatile long lastSequence;
    private volatile boolean closed;
    private IOException writeFailure;

    private Sediment(Storage storage, Options options) {
        this.storage = storage;
        this.options = options;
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
        try {
            Sediment db = new Sediment(storage, options);
            db.dbLock = lock;
            db.start();
            return db;
        } catch (IOException | RuntimeException e) {
            lock.close();
            throw e;
        }
    }

    /**
     * Replays every write-ahead log in file-number order, then starts a new log.
     *
     * <p>Old logs are never appended to, so a torn tail can stay where it is. Each replayed log is fsynced before
     * the new log takes writes: otherwise a crash could keep the new log while losing the unsynced end of an old
     * one, and the database would reopen with a gap in its history.
     */
    private void start() throws IOException {
        List<Long> logNumbers = new ArrayList<>();
        for (String name : storage.list()) {
            FileNames.parseLog(name).ifPresent(logNumbers::add);
        }
        Collections.sort(logNumbers);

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
                    apply(decoded.batch, decoded.sequence);
                    batches++;
                }
                if (reader.stopReason() != null) {
                    dropped += reader.droppedBytes();
                    notes.add(name + ": " + reader.stopReason() + ", " + reader.droppedBytes() + " bytes dropped");
                }
            }
            storage.syncFile(name);
        }
        recovery = new RecoveryReport(logNumbers.size(), batches, dropped, notes);

        long next = logNumbers.isEmpty() ? 1 : logNumbers.get(logNumbers.size() - 1) + 1;
        log = new LogWriter(storage.create(FileNames.log(next)));
        storage.syncDirectory();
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
            checkOpen();
            if (writeFailure != null) {
                throw new IOException("an earlier write failed; reopen the database", writeFailure);
            }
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
            apply(batch, first);
        }
    }

    /** Adds a batch to the memtable, then publishes its last sequence so readers see it all at once. */
    private void apply(WriteBatch batch, long firstSequence) {
        long sequence = firstSequence;
        for (WriteBatch.Op op : batch.ops()) {
            memtable.add(sequence++, op.type, op.key, op.value);
        }
        lastSequence = sequence - 1;
    }

    /** The current value for {@code key}, or {@code null} if it has none. */
    public byte[] get(byte[] key) {
        Objects.requireNonNull(key, "key");
        checkOpen();
        Lookup lookup = memtable.get(key, lastSequence);
        return lookup.state() == Lookup.State.FOUND ? lookup.value().clone() : null;
    }

    /** Makes every write so far durable. Needed only with {@link SyncMode#NONE}. */
    public void sync() throws IOException {
        synchronized (writeLock) {
            checkOpen();
            if (writeFailure != null) {
                throw new IOException("an earlier write failed; reopen the database", writeFailure);
            }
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
                } finally {
                    dbLock.close();
                }
            }
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("database is closed");
        }
    }
}
