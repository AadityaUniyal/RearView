package io.github.aadityauniyal.rearview.admin;

import java.io.IOException;
import java.util.List;

/** Where the feeds admins add are kept. */
public interface FeedStore {

    /** Every feed, by id. */
    List<FeedSettings> all() throws IOException;

    /** Adds a feed, or replaces the one with its id. */
    void put(FeedSettings settings) throws IOException;

    void remove(String feedId) throws IOException;

    /**
     * Gives out a feed number no feed has had before, so a removed feed's stored data is never taken for a new
     * feed's.
     */
    int takeNumber() throws IOException;
}
