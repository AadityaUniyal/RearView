package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.feed.Feed;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A feed as the server keeps it: the feed an admin described, the number its data is stored under, and the short
 * name of the city it serves in URLs. The feed's key is not here: it is kept apart, in {@link FeedKeys}.
 *
 * @param feed      what the admin entered
 * @param number    the feed number its data is stored under; given once and never given to another feed
 * @param slug      the city's part of every public URL, such as {@code delhi}
 * @param addedAt   when the feed was added
 * @param changedAt when it was last edited, paused or resumed
 */
public record FeedSettings(Feed feed, int number, String slug, Instant addedAt, Instant changedAt) {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    /** The longest city name, publisher name, URL and licence note accepted. */
    public static final int MAX_NAME = 80;
    public static final int MAX_AGENCY = 120;
    public static final int MAX_URL = 2048;
    public static final int MAX_LICENCE_NOTE = 2000;

    /** The longest poll interval: a feed polled less often than this says too little about waits. */
    public static final Duration MAX_POLL_INTERVAL = Duration.ofMinutes(5);

    public FeedSettings {
        Objects.requireNonNull(feed, "feed");
        Objects.requireNonNull(slug, "slug");
        Objects.requireNonNull(addedAt, "addedAt");
        Objects.requireNonNull(changedAt, "changedAt");
        if (number < 0 || number >= Keys.SERVER) {
            throw new IllegalArgumentException("feed number must be 0 to " + (Keys.SERVER - 1));
        }
        if (!isSlug(slug)) {
            throw new IllegalArgumentException("a city's short name is lower-case letters, digits and single "
                    + "hyphens, at most 40 characters");
        }
        if (feed.city().length() > MAX_NAME || CONTROL.matcher(feed.city()).find()) {
            throw new IllegalArgumentException("the city name must be at most " + MAX_NAME
                    + " characters, on one line");
        }
        if (feed.agency().length() > MAX_AGENCY || CONTROL.matcher(feed.agency()).find()) {
            throw new IllegalArgumentException("the publisher's name must be at most " + MAX_AGENCY
                    + " characters, on one line");
        }
        if (feed.staticGtfsUrl().toString().length() > MAX_URL || feed.liveUrl().toString().length() > MAX_URL) {
            throw new IllegalArgumentException("URLs must be at most " + MAX_URL + " characters");
        }
        if (feed.licenceNote().length() > MAX_LICENCE_NOTE) {
            throw new IllegalArgumentException("the licence note must be at most " + MAX_LICENCE_NOTE
                    + " characters");
        }
        if (feed.pollInterval().compareTo(MAX_POLL_INTERVAL) > 0) {
            throw new IllegalArgumentException("poll interval must be at most " + MAX_POLL_INTERVAL.toSeconds()
                    + " seconds");
        }
    }

    /** Whether a string could be a city's short name. */
    public static boolean isSlug(String text) {
        return text.length() <= 40 && SLUG.matcher(text).matches();
    }

    public String id() {
        return feed.id();
    }

    /** A copy with another feed and short name, changed now. */
    public FeedSettings edited(Feed newFeed, String newSlug, Instant now) {
        return new FeedSettings(newFeed, number, newSlug, addedAt, now);
    }
}
