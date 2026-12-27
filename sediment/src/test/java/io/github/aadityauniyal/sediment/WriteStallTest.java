package io.github.aadityauniyal.sediment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.aadityauniyal.sediment.storage.ReadableFile;
import io.github.aadityauniyal.sediment.storage.SimStorage;
import io.github.aadityauniyal.sediment.storage.Storage;
import io.github.aadityauniyal.sediment.storage.WritableFile;
import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class WriteStallTest {

    /** Storage whose table reads are slow. Compaction reads tables and flushes do not, so compaction falls behind. */
    private static final class SlowTables implements Storage {
        private final Storage inner;
        private final long micros;

        SlowTables(Storage inner, long micros) {
            this.inner = inner;
            this.micros = micros;
        }

        @Override
        public WritableFile create(String name) throws IOException {
            return inner.create(name);
        }

        @Override
        public ReadableFile open(String name) throws IOException {
            ReadableFile file = inner.open(name);
            if (!name.endsWith(".sst")) {
                return file;
            }
            return new ReadableFile() {
                @Override
                public long size() throws IOException {
                    return file.size();
                }

                @Override
                public void readFully(long position, byte[] destination, int offset, int length) throws IOException {
                    try {
                        Thread.sleep(micros / 1000, (int) (micros % 1000) * 1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException();
                    }
                    file.readFully(position, destination, offset, length);
                }

                @Override
                public void close() throws IOException {
                    file.close();
                }
            };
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
        public void syncFile(String name) throws IOException {
            inner.syncFile(name);
        }

        @Override
        public Closeable lock(String name) throws IOException {
            return inner.lock(name);
        }
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void levelZeroNeverGrowsPastTheStopTrigger() throws IOException {
        Options options = Options.defaults()
                .withSyncMode(SyncMode.NONE)
                .withMemtableBytes(512)
                .withLevelZeroCompactionTrigger(2)
                .withLevelZeroSlowdownTrigger(3)
                .withLevelZeroStopTrigger(4)
                .withTargetFileBytes(4096)
                // A small level 1 keeps compactions into level 2 busy while level 0 fills.
                .withLevelOneBytes(256)
                .withBackgroundWork(true);
        try (Sediment db = Sediment.open(new SlowTables(new SimStorage(1), 2000), options)) {
            // Write until both kinds of stall have happened, so the bound below is tested under pressure.
            int written = 0;
            while (written < 20_000 && (db.waitsForCompaction() == 0 || db.writesDelayed() == 0)) {
                db.put(b(String.format("key%05d", written)), b("value-with-some-padding-" + written));
                written++;
                int levelZero = db.filesPerLevel()[0];
                assertTrue(levelZero <= 4, "level 0 reached " + levelZero + " files after " + written + " writes");
            }
            assertTrue(db.waitsForCompaction() > 0, "writes never waited for compaction: the test proves nothing");
            assertTrue(db.writesDelayed() > 0, "writes were never slowed down");
            for (int i = 0; i < written; i += 7) {
                assertArrayEquals(b("value-with-some-padding-" + i), db.get(b(String.format("key%05d", i))));
            }
        }
    }

    @Test
    void triggersMustBeInOrder() {
        Options options = Options.defaults().withLevelZeroCompactionTrigger(8).withLevelZeroSlowdownTrigger(4);
        assertThrows(IllegalArgumentException.class, () -> Sediment.open(new SimStorage(2), options));
    }
}
