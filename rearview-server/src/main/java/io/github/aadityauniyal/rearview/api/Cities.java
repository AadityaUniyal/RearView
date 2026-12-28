package io.github.aadityauniyal.rearview.api;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * The cities the server serves now, by short name. Cities come and go while it runs, as an admin adds, pauses and
 * removes feeds; each city has its own feed, so no two share a feed number.
 */
public final class Cities {

    private final ConcurrentSkipListMap<String, City> bySlug = new ConcurrentSkipListMap<>();

    /** Adds a city; refuses one whose short name or feed number is already taken. */
    public synchronized void add(City city) {
        if (bySlug.containsKey(city.slug())) {
            throw new IllegalArgumentException("a city named " + city.slug() + " is already served");
        }
        if (bySlug.values().stream().anyMatch(c -> c.feed() == city.feed())) {
            throw new IllegalArgumentException("feed " + city.feed() + " already belongs to a city");
        }
        bySlug.put(city.slug(), city);
    }

    public synchronized void remove(String slug) {
        bySlug.remove(slug);
    }

    public Optional<City> find(String slug) {
        return City.isSlug(slug) ? Optional.ofNullable(bySlug.get(slug)) : Optional.empty();
    }

    /** Every city, by short name. */
    public List<City> all() {
        return List.copyOf(bySlug.values());
    }
}
