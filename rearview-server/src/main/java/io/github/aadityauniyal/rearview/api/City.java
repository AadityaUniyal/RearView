package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.core.Keys;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * A city the API serves: one feed, known by a short name in its URLs.
 *
 * @param slug      the city's part of every URL, such as {@code delhi}: lower-case letters, digits and single
 *                  hyphens, at most 40 characters
 * @param name      the name people read
 * @param feed      the feed number its data is stored under
 * @param timetable   its current static GTFS, which can be swapped when the publisher updates it
 * @param pings       where its pings are stored
 * @param reliability where its arrivals and hourly summaries are stored
 * @param live        each vehicle's latest ping, kept up to date by its ingest
 * @param credit      who publishes its data, and what their licence asks the city's pages to say
 */
public record City(String slug, String name, int feed, Supplier<StaticGtfs> timetable, PingStore pings,
        ReliabilityStore reliability, LatestPositions live, Credit credit) {

    /**
     * @param publisher   who publishes the city's feed and timetable; empty when there is no one to credit
     * @param licenceNote the credit or terms the publisher's licence asks for, in the admin's words
     */
    public record Credit(String publisher, String licenceNote) {

        public static final Credit NONE = new Credit("", "");

        public Credit {
            Objects.requireNonNull(publisher, "publisher");
            Objects.requireNonNull(licenceNote, "licenceNote");
        }
    }

    /** A city with no publisher to credit, as in tests. */
    public City(String slug, String name, int feed, Supplier<StaticGtfs> timetable, PingStore pings,
            ReliabilityStore reliability, LatestPositions live) {
        this(slug, name, feed, timetable, pings, reliability, live, Credit.NONE);
    }

    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    public City {
        Objects.requireNonNull(slug, "slug");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(timetable, "timetable");
        Objects.requireNonNull(pings, "pings");
        Objects.requireNonNull(reliability, "reliability");
        Objects.requireNonNull(live, "live");
        Objects.requireNonNull(credit, "credit");
        if (slug.length() > 40 || !SLUG.matcher(slug).matches()) {
            throw new IllegalArgumentException("a city's short name is lower-case letters, digits and single "
                    + "hyphens, at most 40 characters: " + slug);
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("a city needs a name");
        }
        if (feed < 0 || feed >= Keys.SERVER) {
            // The last id holds the server's own records.
            throw new IllegalArgumentException("feed number must be 0 to " + (Keys.SERVER - 1));
        }
    }

    /** Whether a string could be a city's short name, so a URL can be refused before anything is looked up. */
    public static boolean isSlug(String text) {
        return text.length() <= 40 && SLUG.matcher(text).matches();
    }
}
