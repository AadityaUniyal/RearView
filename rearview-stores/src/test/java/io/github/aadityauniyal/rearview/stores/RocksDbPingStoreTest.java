package io.github.aadityauniyal.rearview.stores;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.PingStoreContract;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RocksDbPingStoreTest extends PingStoreContract {

    @TempDir
    Path dir;

    @Override
    protected PingStore open() throws IOException {
        return RocksDbPingStore.open(dir);
    }

    @Test
    void readsBackFromTableFilesAsWellAsTheMemtable() throws IOException {
        try (RocksDbPingStore store = RocksDbPingStore.open(dir)) {
            store.write(List.of(ping(1, "a", 1000, "R"), ping(1, "b", 1000, "R")));
            store.flush();
            store.write(List.of(ping(1, "a", 1000, "S"), ping(1, "a", 2000, "R")));
            assertEquals(List.of(ping(1, "a", 1000, "S"), ping(1, "a", 2000, "R")),
                    store.vehicleTrack(1, "a", 0, 9000, 100));
            assertEquals(List.of(ping(1, "b", 1000, "R"), ping(1, "a", 2000, "R")),
                    store.routePings(1, "R", 0, 9000, 100));
        }
    }
}
