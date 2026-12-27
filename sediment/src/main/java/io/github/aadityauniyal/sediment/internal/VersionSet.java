package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.Storage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The database's current {@link Version} plus its counters, kept durable in a manifest.
 *
 * <p>The manifest is a log (same record format as the write-ahead log) of {@link VersionEdit}s. The file
 * {@code CURRENT} names the live manifest. A new manifest starts with one edit describing the whole state, and
 * {@code CURRENT} is switched to it by writing a temporary file, syncing it and renaming it over the old one, so
 * {@code CURRENT} always names a complete manifest.
 *
 * <p>{@link #logAndApply} syncs each edit before the new version becomes visible, so nothing ever depends on an
 * edit a crash could lose. A torn final record therefore belongs to an edit that never took effect, and recovery
 * ignores it.
 */
public final class VersionSet implements Closeable {

    private final Storage storage;
    private Version current = Version.EMPTY;
    private long logNumber;
    private long nextFileNumber = 1;
    private long lastSequence;
    private long manifestNumber;
    private LogWriter manifest;
    private long manifestBytesDropped;

    private VersionSet(Storage storage) {
        this.storage = storage;
    }

    /** State for a database that has no manifest yet. Nothing is written until {@link #writeSnapshot()}. */
    public static VersionSet empty(Storage storage) {
        return new VersionSet(storage);
    }

    /** Rebuilds the state from the manifest that {@code CURRENT} names. */
    public static VersionSet recover(Storage storage) throws IOException {
        VersionSet set = new VersionSet(storage);
        String name = readCurrent(storage);
        set.manifestNumber = FileNames.parseManifest(name).getAsLong();
        set.markFileNumberUsed(set.manifestNumber);
        try (ReadableFile file = storage.open(name)) {
            LogReader reader = new LogReader(file);
            for (byte[] record = reader.next(); record != null; record = reader.next()) {
                set.applyToState(VersionEdit.decode(record));
            }
            set.manifestBytesDropped = reader.droppedBytes();
        }
        return set;
    }

    public static boolean exists(Storage storage) throws IOException {
        return storage.exists(FileNames.CURRENT);
    }

    public synchronized Version current() {
        return current;
    }

    public synchronized long logNumber() {
        return logNumber;
    }

    public synchronized long lastSequence() {
        return lastSequence;
    }

    public synchronized long nextFileNumber() {
        return nextFileNumber;
    }

    public synchronized long manifestNumber() {
        return manifestNumber;
    }

    /** Bytes ignored at the end of the manifest during recovery: an edit torn by a crash. */
    public synchronized long manifestBytesDropped() {
        return manifestBytesDropped;
    }

    public synchronized long newFileNumber() {
        return nextFileNumber++;
    }

    /** Makes sure {@code number} is never handed out again, e.g. for a file found on disk. */
    public synchronized void markFileNumberUsed(long number) {
        if (number >= nextFileNumber) {
            nextFileNumber = number + 1;
        }
    }

    /**
     * Records {@code edit} durably, then makes the resulting version current. The edit is stamped with the next
     * file number, so numbers handed out before it can never be reused after a crash.
     */
    public synchronized void logAndApply(VersionEdit edit) throws IOException {
        if (manifest == null) {
            throw new IllegalStateException("no manifest is open; call writeSnapshot first");
        }
        edit.setNextFileNumber(nextFileNumber);
        Version next = current.apply(edit);
        manifest.add(edit.encode());
        manifest.sync();
        install(edit, next);
    }

    /**
     * Starts a new manifest holding the whole current state, points {@code CURRENT} at it and deletes the old
     * manifest. Keeps the manifest from growing without bound across reopens.
     */
    public synchronized void writeSnapshot() throws IOException {
        long number = newFileNumber();
        VersionEdit snapshot = new VersionEdit()
                .setLogNumber(logNumber)
                .setNextFileNumber(nextFileNumber)
                .setLastSequence(lastSequence);
        for (int level = 0; level < Version.LEVELS; level++) {
            for (FileMeta file : current.files(level)) {
                snapshot.addFile(level, file);
            }
        }
        LogWriter fresh = new LogWriter(storage.create(FileNames.manifest(number)));
        try {
            fresh.add(snapshot.encode());
            fresh.sync();
            storage.syncDirectory();
            setCurrent(storage, FileNames.manifest(number));
        } catch (IOException | RuntimeException e) {
            fresh.close();
            throw e;
        }
        long old = manifestNumber;
        if (manifest != null) {
            manifest.close();
        }
        manifest = fresh;
        manifestNumber = number;
        if (old != 0 && storage.exists(FileNames.manifest(old))) {
            storage.delete(FileNames.manifest(old));
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (manifest != null) {
            manifest.close();
            manifest = null;
        }
    }

    private void applyToState(VersionEdit edit) throws CorruptionException {
        install(edit, current.apply(edit));
    }

    private void install(VersionEdit edit, Version next) {
        current = next;
        if (edit.logNumber() != null) {
            logNumber = edit.logNumber();
        }
        if (edit.lastSequence() != null) {
            lastSequence = edit.lastSequence();
        }
        if (edit.nextFileNumber() != null) {
            markFileNumberUsed(edit.nextFileNumber() - 1);
        }
        for (VersionEdit.LevelFile added : edit.newFiles()) {
            markFileNumberUsed(added.file().number());
        }
    }

    private static void setCurrent(Storage storage, String manifestName) throws IOException {
        try (WritableFile temp = storage.create(FileNames.CURRENT_TEMP)) {
            temp.append((manifestName + "\n").getBytes(StandardCharsets.UTF_8));
            temp.sync();
        }
        storage.rename(FileNames.CURRENT_TEMP, FileNames.CURRENT);
        storage.syncDirectory();
    }

    private static String readCurrent(Storage storage) throws IOException {
        String contents;
        try (ReadableFile file = storage.open(FileNames.CURRENT)) {
            long size = file.size();
            if (size > 100) {
                throw new CorruptionException("CURRENT is " + size + " bytes; expected a manifest name");
            }
            contents = new String(file.read(0, (int) size), StandardCharsets.UTF_8);
        }
        if (!contents.endsWith("\n")) {
            throw new CorruptionException("CURRENT does not end with a newline: " + contents);
        }
        String name = contents.substring(0, contents.length() - 1);
        if (FileNames.parseManifest(name).isEmpty()) {
            throw new CorruptionException("CURRENT does not name a manifest: " + name);
        }
        if (!storage.exists(name)) {
            throw new CorruptionException("CURRENT names " + name + ", which does not exist");
        }
        return name;
    }
}
