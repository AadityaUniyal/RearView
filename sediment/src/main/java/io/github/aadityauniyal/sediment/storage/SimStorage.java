package io.github.aadityauniyal.sediment.storage;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * An in-memory {@link Storage} that can crash, for testing what survives a power cut.
 *
 * <p>It follows the durability rules in {@link Storage} strictly:
 * <ul>
 *   <li>A file keeps only the bytes it had at its last {@code sync()}, plus a random prefix of the bytes written
 *       after it. The random prefix models a write torn part-way through.</li>
 *   <li>The directory goes back to how it was at the last {@code syncDirectory()}: files created since then
 *       disappear, and renames and deletes since then are undone.</li>
 * </ul>
 * Every handle opened before a crash stops working, as if the process had died. The randomness comes from a
 * seed, so any failing crash can be replayed exactly.
 */
public final class SimStorage implements Storage {

    private final Random random;
    private Map<String, SimFile> live = new HashMap<>();
    private Map<String, SimFile> durable = new HashMap<>();
    private final Set<String> locks = new HashSet<>();
    private int generation;
    private long syncCalls;

    public SimStorage(long seed) {
        this.random = new Random(seed);
    }

    /** Throws away everything not yet durable, tearing unsynced writes at a random byte. */
    public synchronized void crash() {
        generation++;
        locks.clear();
        Map<String, SimFile> survivors = new HashMap<>();
        for (Map.Entry<String, SimFile> entry : durable.entrySet()) {
            SimFile file = entry.getValue();
            int unsynced = file.length - file.syncedLength;
            int kept = file.syncedLength + random.nextInt(unsynced + 1);
            SimFile copy = new SimFile(Arrays.copyOf(file.data, kept));
            survivors.put(entry.getKey(), copy);
        }
        live = survivors;
        durable = new HashMap<>(survivors);
    }

    /** How many times any file has been synced; lets tests check that the engine syncs at all. */
    public synchronized long syncCalls() {
        return syncCalls;
    }

    @Override
    public synchronized WritableFile create(String name) {
        SimFile file = new SimFile(new byte[0]);
        live.put(Storage.checkName(name), file);
        return new SimWritableFile(file, generation);
    }

    @Override
    public synchronized ReadableFile open(String name) throws IOException {
        SimFile file = live.get(Storage.checkName(name));
        if (file == null) {
            throw new NoSuchFileException(name);
        }
        return new SimReadableFile(file, generation);
    }

    @Override
    public synchronized boolean exists(String name) {
        return live.containsKey(Storage.checkName(name));
    }

    @Override
    public synchronized List<String> list() {
        List<String> names = new ArrayList<>(live.keySet());
        names.sort(null);
        return names;
    }

    @Override
    public synchronized void delete(String name) throws IOException {
        if (live.remove(Storage.checkName(name)) == null) {
            throw new NoSuchFileException(name);
        }
    }

    @Override
    public synchronized void rename(String from, String to) throws IOException {
        SimFile file = live.remove(Storage.checkName(from));
        if (file == null) {
            throw new NoSuchFileException(from);
        }
        live.put(Storage.checkName(to), file);
    }

    @Override
    public synchronized void syncDirectory() {
        durable = new HashMap<>(live);
    }

    /** Locks belong to the process, not the disk: a crash releases them all. */
    @Override
    public synchronized Closeable lock(String name) throws IOException {
        String checked = Storage.checkName(name);
        if (!locks.add(checked)) {
            throw new IOException("database is already open: " + name + " is locked");
        }
        int lockGeneration = generation;
        return () -> {
            synchronized (SimStorage.this) {
                if (lockGeneration == generation) {
                    locks.remove(checked);
                }
            }
        };
    }

    @Override
    public synchronized void syncFile(String name) throws IOException {
        SimFile file = live.get(Storage.checkName(name));
        if (file == null) {
            throw new NoSuchFileException(name);
        }
        file.syncedLength = file.length;
        syncCalls++;
    }

    private synchronized void checkAlive(int handleGeneration) throws IOException {
        if (handleGeneration != generation) {
            throw new IOException("storage crashed; this handle is gone");
        }
    }

    /** File contents. Guarded by the enclosing SimStorage's lock. */
    private static final class SimFile {
        byte[] data;
        int length;
        int syncedLength;

        SimFile(byte[] contents) {
            this.data = contents;
            this.length = contents.length;
            this.syncedLength = contents.length;
        }
    }

    private final class SimWritableFile implements WritableFile {
        private final SimFile file;
        private final int handleGeneration;

        SimWritableFile(SimFile file, int handleGeneration) {
            this.file = file;
            this.handleGeneration = handleGeneration;
        }

        @Override
        public void append(byte[] bytes, int offset, int length) throws IOException {
            synchronized (SimStorage.this) {
                checkAlive(handleGeneration);
                if (file.length + length > file.data.length) {
                    file.data = Arrays.copyOf(file.data, Math.max(file.length + length, file.data.length * 2));
                }
                System.arraycopy(bytes, offset, file.data, file.length, length);
                file.length += length;
            }
        }

        @Override
        public void sync() throws IOException {
            synchronized (SimStorage.this) {
                checkAlive(handleGeneration);
                file.syncedLength = file.length;
                syncCalls++;
            }
        }

        @Override
        public long size() {
            synchronized (SimStorage.this) {
                return file.length;
            }
        }

        @Override
        public void close() {
        }
    }

    private final class SimReadableFile implements ReadableFile {
        private final SimFile file;
        private final int handleGeneration;

        SimReadableFile(SimFile file, int handleGeneration) {
            this.file = file;
            this.handleGeneration = handleGeneration;
        }

        @Override
        public long size() throws IOException {
            synchronized (SimStorage.this) {
                checkAlive(handleGeneration);
                return file.length;
            }
        }

        @Override
        public void readFully(long position, byte[] destination, int offset, int length) throws IOException {
            synchronized (SimStorage.this) {
                checkAlive(handleGeneration);
                if (position < 0 || position + length > file.length) {
                    throw new EOFException("file ends before position " + (position + length));
                }
                System.arraycopy(file.data, (int) position, destination, offset, length);
            }
        }

        @Override
        public void close() {
        }
    }
}
