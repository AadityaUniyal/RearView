package io.github.aadityauniyal.sediment.internal;

import io.github.aadityauniyal.sediment.CorruptionException;
import io.github.aadityauniyal.sediment.storage.Storage;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps each table open after its first use, so its footer, index and filter are read and checked only once.
 * Every table a version names stays open; with a few hundred tables this is cheap. A size limit with eviction can
 * come later if the benchmarks show a need.
 */
public final class TableCache implements Closeable {

    private final Storage storage;
    private final Map<Long, Table> open = new HashMap<>();

    public TableCache(Storage storage) {
        this.storage = storage;
    }

    public synchronized Table get(long number) throws IOException {
        Table table = open.get(number);
        if (table == null) {
            try {
                table = Table.open(storage.open(FileNames.table(number)));
            } catch (NoSuchFileException e) {
                throw new CorruptionException(FileNames.table(number) + " is listed in the manifest but missing");
            }
            open.put(number, table);
        }
        return table;
    }

    /** Closes and forgets a table, e.g. once it has been deleted. */
    public synchronized void evict(long number) throws IOException {
        Table table = open.remove(number);
        if (table != null) {
            table.close();
        }
    }

    @Override
    public synchronized void close() throws IOException {
        IOException first = null;
        List<Table> tables = new ArrayList<>(open.values());
        open.clear();
        for (Table table : tables) {
            try {
                table.close();
            } catch (IOException e) {
                first = first == null ? e : first;
            }
        }
        if (first != null) {
            throw first;
        }
    }
}
