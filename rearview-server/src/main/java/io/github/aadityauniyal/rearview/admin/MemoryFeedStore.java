package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.core.Keys;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListMap;

/** Feeds kept in memory, for a server started without a store and for tests. */
public final class MemoryFeedStore implements FeedStore {

    private final ConcurrentSkipListMap<String, FeedSettings> byId = new ConcurrentSkipListMap<>();
    private int next;

    /** @param firstNumber the first feed number to give out */
    public MemoryFeedStore(int firstNumber) {
        this.next = firstNumber;
    }

    @Override
    public List<FeedSettings> all() {
        return List.copyOf(byId.values());
    }

    @Override
    public void put(FeedSettings settings) {
        byId.put(settings.id(), settings);
    }

    @Override
    public void remove(String feedId) {
        byId.remove(feedId);
    }

    @Override
    public synchronized int takeNumber() throws IOException {
        if (next >= Keys.SERVER) {
            throw new IOException("every feed number has been given out");
        }
        return next++;
    }
}
