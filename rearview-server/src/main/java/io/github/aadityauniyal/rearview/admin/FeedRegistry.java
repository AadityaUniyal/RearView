package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.rearview.health.HealthWindow;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The feeds admins have added: adding, editing, pausing, resuming and removing them, each kept in the store before
 * the runner is told. Changes take turns, so two admins cannot give two feeds the same id or short name.
 *
 * <p>A feed's key is never sent to a host it was not entered for: an edit that moves the live feed to another
 * host must give the key again.
 */
public final class FeedRegistry {

    /** Feed numbers below this are kept for the server's own cities, such as the simulated one. */
    public static final int FIRST_NUMBER = 2;

    /** A feed id or short name already taken. */
    public static final class ConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ConflictException(String message) {
            super(message);
        }
    }

    /** No feed has the id asked for. */
    public static final class NoSuchFeedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        NoSuchFeedException(String id) {
            super("no feed has the id " + id);
        }
    }

    private final Clock clock;
    private final Set<String> reservedSlugs = new HashSet<>();
    private final Map<String, FeedSettings> byId = new TreeMap<>();
    private FeedStore store = new MemoryFeedStore(FIRST_NUMBER);
    private FeedKeys keys = new MemoryFeedKeys();
    private FeedRunner runner = FeedRunner.NONE;

    public FeedRegistry(Clock clock) {
        this.clock = clock;
    }

    /** Keeps feeds and keys in these stores from now on, and starts every active feed already in them. */
    public synchronized void use(FeedStore newStore, FeedKeys newKeys, FeedRunner newRunner) throws IOException {
        for (String id : byId.keySet()) {
            runner.stop(id);
        }
        List<FeedSettings> stored = newStore.all();
        byId.clear();
        store = newStore;
        keys = newKeys;
        runner = newRunner;
        for (FeedSettings settings : stored) {
            byId.put(settings.id(), settings);
        }
        for (FeedSettings settings : stored) {
            startIfActive(settings);
        }
    }

    /** Keeps a short name for a city the server serves itself, so no feed can take it. */
    public synchronized void reserveSlug(String slug) {
        reservedSlugs.add(slug);
    }

    public synchronized List<FeedSettings> all() {
        return List.copyOf(byId.values());
    }

    public synchronized Optional<FeedSettings> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public synchronized boolean hasKey(String id) throws IOException {
        return keys.get(id).isPresent();
    }

    /** A feed's stored key, for testing the feed; never for showing. */
    public synchronized Optional<Secret> key(String id) throws IOException {
        existing(id);
        return keys.get(id);
    }

    /** What a feed is doing now. */
    public synchronized FeedRunner.RunState state(String id) throws IOException {
        FeedSettings settings = existing(id);
        if (settings.feed().status() == FeedStatus.PAUSED) {
            return new FeedRunner.RunState("paused", "resume it to poll it again");
        }
        if (settings.feed().needsKey() && keys.get(id).isEmpty()) {
            return new FeedRunner.RunState("needs a key", "edit the feed to give its key");
        }
        return runner.state(id);
    }

    /** How usable a feed's snapshots have been lately; nothing for a feed that is not being polled. */
    public List<HealthWindow.Period> health(String id) throws IOException {
        FeedRunner current;
        synchronized (this) {
            existing(id);
            current = runner;
        }
        // Outside the lock: measuring a large city takes a moment, and admins' changes need not wait for it.
        return current.health(id);
    }

    /** Adds a feed, active, under a feed number no feed has had. */
    public synchronized FeedSettings add(Feed feed, String slug, Optional<Secret> key) throws IOException {
        if (byId.containsKey(feed.id())) {
            throw new ConflictException("a feed with the id " + feed.id() + " already exists");
        }
        checkSlugFree(slug, Optional.empty());
        checkKey(feed, key, Optional.empty());
        Feed active = feed.withStatus(FeedStatus.ACTIVE);
        // Checked in full, and the key kept, before a number is taken, so a refused feed uses none.
        new FeedSettings(active, FIRST_NUMBER, slug, clock.instant(), clock.instant());
        if (key.isPresent()) {
            keys.put(feed.id(), key.get());
        } else {
            keys.remove(feed.id());
        }
        FeedSettings settings = new FeedSettings(active, store.takeNumber(), slug, clock.instant(), clock.instant());
        store.put(settings);
        byId.put(settings.id(), settings);
        startIfActive(settings);
        return settings;
    }

    /**
     * Replaces what an admin entered for a feed, keeping its number and whether it is paused. With no new key the
     * stored one stays, unless the feed no longer takes a key.
     */
    public synchronized FeedSettings edit(String id, Feed feed, String slug, Optional<Secret> newKey)
            throws IOException {
        FeedSettings before = existing(id);
        if (!feed.id().equals(id)) {
            throw new IllegalArgumentException("a feed's id cannot be changed; remove the feed and add it again");
        }
        checkSlugFree(slug, Optional.of(id));
        Optional<Secret> stored = keys.get(id);
        if (newKey.isEmpty() && feed.needsKey() && stored.isPresent()
                && !sameOrigin(before.feed().liveUrl(), feed.liveUrl())) {
            throw new IllegalArgumentException("the live feed is moving to another host, so give its key again");
        }
        checkKey(feed, newKey, stored);
        FeedSettings after = before.edited(feed.withStatus(before.feed().status()), slug, clock.instant());
        if (!feed.needsKey()) {
            keys.remove(id);
        } else if (newKey.isPresent()) {
            keys.put(id, newKey.get());
        }
        keep(after);
        runner.stop(id);
        startIfActive(after);
        return after;
    }

    public synchronized FeedSettings pause(String id) throws IOException {
        FeedSettings before = existing(id);
        if (before.feed().status() == FeedStatus.PAUSED) {
            return before;
        }
        FeedSettings after = keep(before.edited(before.feed().withStatus(FeedStatus.PAUSED), before.slug(),
                clock.instant()));
        runner.stop(id);
        return after;
    }

    public synchronized FeedSettings resume(String id) throws IOException {
        FeedSettings before = existing(id);
        if (before.feed().status() == FeedStatus.ACTIVE) {
            return before;
        }
        if (before.feed().needsKey() && keys.get(id).isEmpty()) {
            throw new IllegalArgumentException("this feed needs a key; edit the feed to give it, then resume it");
        }
        FeedSettings after = keep(before.edited(before.feed().withStatus(FeedStatus.ACTIVE), before.slug(),
                clock.instant()));
        startIfActive(after);
        return after;
    }

    /**
     * Stops a feed and forgets it and its key. Its stored data stays under its number, which no other feed will
     * be given, until retention removes the pings.
     */
    public synchronized void remove(String id) throws IOException {
        existing(id);
        store.remove(id);
        keys.remove(id);
        byId.remove(id);
        runner.stop(id);
    }

    private FeedSettings keep(FeedSettings settings) throws IOException {
        store.put(settings);
        byId.put(settings.id(), settings);
        return settings;
    }

    private FeedSettings existing(String id) {
        FeedSettings settings = byId.get(id);
        if (settings == null) {
            throw new NoSuchFeedException(id);
        }
        return settings;
    }

    private void startIfActive(FeedSettings settings) throws IOException {
        if (settings.feed().status() != FeedStatus.ACTIVE) {
            return;
        }
        Optional<Secret> key = keys.get(settings.id());
        if (settings.feed().needsKey() && key.isEmpty()) {
            return;
        }
        runner.start(settings, key);
    }

    private void checkSlugFree(String slug, Optional<String> editing) {
        List<String> taken = new ArrayList<>(reservedSlugs);
        byId.values().stream().filter(s -> editing.isEmpty() || !s.id().equals(editing.get()))
                .map(FeedSettings::slug).forEach(taken::add);
        if (taken.contains(slug)) {
            throw new ConflictException("the short name " + slug + " is already used by another city");
        }
    }

    private static void checkKey(Feed feed, Optional<Secret> given, Optional<Secret> stored) {
        if (!feed.needsKey() && given.isPresent()) {
            throw new IllegalArgumentException("a feed whose key placement is NONE takes no key");
        }
        if (feed.needsKey() && given.isEmpty() && stored.isEmpty()) {
            throw new IllegalArgumentException("this feed needs a key");
        }
    }

    /** Whether two URLs reach the same scheme, host and port. */
    static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().toLowerCase(Locale.ROOT).equals(b.getHost().toLowerCase(Locale.ROOT))
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return uri.getScheme().equalsIgnoreCase("https") ? 443 : 80;
    }
}
