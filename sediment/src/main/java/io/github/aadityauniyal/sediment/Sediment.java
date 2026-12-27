package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.internal.FileNames;
import io.github.aadityauniyal.sediment.internal.InternalKey;
import io.github.aadityauniyal.sediment.internal.LogWriter;
import io.github.aadityauniyal.sediment.internal.Memtable;
import io.github.aadityauniyal.sediment.storage.DiskStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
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
    private final Object writeLock = new Object();
    private final Memtable memtable = new Memtable();

    private LogWriter log;
    private volatile long lastSequence;
    private volatile boolean closed;
    private IOException writeFailure;

    private Sediment(Storage storage) {
        this.storage = storage;
    }

    public static Sediment open(Path directory, Options options) throws IOException {
        return open(new DiskStorage(directory), options);
    }

    public static Sediment open(Storage storage, Options options) throws IOException {
        Objects.requireNonNull(options, "options");
        Sediment db = new Sediment(storage);
        db.start();
        return db;
    }

    private void start() throws IOException {
        for (String name : storage.list()) {
            if (FileNames.parseLog(name).isPresent()) {
                // Replaying existing logs is the next step; refuse rather than silently ignore them.
                throw new IllegalStateException("database has existing logs and recovery is not implemented yet");
            }
        }
        log = new LogWriter(storage.create(FileNames.log(1)));
        storage.syncDirectory();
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
                log.sync();
            } catch (IOException e) {
                writeFailure = e;
                throw e;
            }
            long sequence = first;
            for (WriteBatch.Op op : batch.ops()) {
                memtable.add(sequence++, op.type, op.key, op.value);
            }
            lastSequence = last;
        }
    }

    /** The current value for {@code key}, or {@code null} if it has none. */
    public byte[] get(byte[] key) {
        Objects.requireNonNull(key, "key");
        checkOpen();
        Memtable.Lookup lookup = memtable.get(key, lastSequence);
        return lookup.state() == Memtable.Lookup.State.FOUND ? lookup.value().clone() : null;
    }

    @Override
    public void close() throws IOException {
        synchronized (writeLock) {
            if (closed) {
                return;
            }
            closed = true;
            log.close();
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("database is closed");
        }
    }
}
