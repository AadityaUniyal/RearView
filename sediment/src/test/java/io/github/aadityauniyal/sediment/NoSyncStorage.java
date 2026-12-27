package io.github.aadityauniyal.sediment;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.Storage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.IOException;
import java.util.List;

/**
 * A deliberately broken storage wrapper whose file syncs do nothing, as if the engine forgot to fsync or the
 * disk lied about it. Used only to prove that the crash tests notice.
 */
final class NoSyncStorage implements Storage {

    final Storage inner;

    NoSyncStorage(Storage inner) {
        this.inner = inner;
    }

    @Override
    public WritableFile create(String name) throws IOException {
        WritableFile file = inner.create(name);
        return new WritableFile() {
            @Override
            public void append(byte[] data, int offset, int length) throws IOException {
                file.append(data, offset, length);
            }

            @Override
            public void sync() {
                // The bug under test: nothing is made durable.
            }

            @Override
            public long size() {
                return file.size();
            }

            @Override
            public void close() throws IOException {
                file.close();
            }
        };
    }

    @Override
    public ReadableFile open(String name) throws IOException {
        return inner.open(name);
    }

    @Override
    public boolean exists(String name) throws IOException {
        return inner.exists(name);
    }

    @Override
    public List<String> list() throws IOException {
        return inner.list();
    }

    @Override
    public void delete(String name) throws IOException {
        inner.delete(name);
    }

    @Override
    public void rename(String from, String to) throws IOException {
        inner.rename(from, to);
    }

    @Override
    public void syncDirectory() throws IOException {
        inner.syncDirectory();
    }

    @Override
    public java.io.Closeable lock(String name) throws IOException {
        return inner.lock(name);
    }

    @Override
    public void syncFile(String name) {
        // Also skipped: replayed logs are never made durable either.
    }
}
