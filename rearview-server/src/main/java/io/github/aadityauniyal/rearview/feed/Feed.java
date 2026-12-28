package io.github.aadityauniyal.rearview.feed;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * One city's bus feed, as an admin adds it: where its static GTFS and its live GTFS-Realtime vehicle positions
 * are, how its key is sent, how often it may be polled, and what its licence says.
 *
 * <p>The id names the feed in recordings and URLs, so it is limited to lower-case letters, digits and dashes and
 * can never be used to reach outside a directory. The key itself is not part of the feed: it is a {@link Secret}
 * kept apart and passed in only when a request is built.
 *
 * @param id            short, stable name such as {@code delhi-buses}
 * @param city          city shown to users
 * @param agency        who publishes the feed, credited on that city's pages
 * @param staticGtfsUrl where the static GTFS zip is
 * @param liveUrl       where the GTFS-Realtime vehicle positions are
 * @param keyPlacement  how the key is sent
 * @param keyName       query parameter or header name for the key; empty when no key is needed
 * @param pollInterval  time between polls, at least what the publisher allows
 * @param licenceNote   what the publisher's licence allows, in the admin's words
 * @param status        whether the feed is polled
 */
public record Feed(
        String id,
        String city,
        String agency,
        URI staticGtfsUrl,
        URI liveUrl,
        KeyPlacement keyPlacement,
        String keyName,
        Duration pollInterval,
        String licenceNote,
        FeedStatus status) {

    private static final Pattern ID = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?");
    private static final Pattern KEY_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /** The shortest poll interval accepted, so a typo cannot hammer a publisher. */
    public static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(5);

    public Feed {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(city, "city");
        Objects.requireNonNull(agency, "agency");
        Objects.requireNonNull(staticGtfsUrl, "staticGtfsUrl");
        Objects.requireNonNull(liveUrl, "liveUrl");
        Objects.requireNonNull(keyPlacement, "keyPlacement");
        Objects.requireNonNull(keyName, "keyName");
        Objects.requireNonNull(pollInterval, "pollInterval");
        Objects.requireNonNull(licenceNote, "licenceNote");
        Objects.requireNonNull(status, "status");
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "feed id must be 1 to 40 lower-case letters, digits or inner dashes: " + id);
        }
        if (city.isBlank() || agency.isBlank()) {
            throw new IllegalArgumentException("city and agency are required");
        }
        checkHttp("static GTFS URL", staticGtfsUrl);
        checkHttp("live feed URL", liveUrl);
        if (keyPlacement == KeyPlacement.NONE) {
            if (!keyName.isEmpty()) {
                throw new IllegalArgumentException("a feed without a key has no key name");
            }
        } else if (!KEY_NAME.matcher(keyName).matches()) {
            throw new IllegalArgumentException("key name must be 1 to 64 letters, digits, '_' or '-'");
        }
        if (pollInterval.compareTo(MIN_POLL_INTERVAL) < 0) {
            throw new IllegalArgumentException("poll interval must be at least " + MIN_POLL_INTERVAL.toSeconds()
                    + " seconds, was " + pollInterval);
        }
    }

    private static void checkHttp(String what, URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))
                || uri.getHost() == null) {
            throw new IllegalArgumentException(what + " must be an http or https URL");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException(what + " must not carry a user name or password");
        }
    }

    /** Whether requests to this feed carry a key. */
    public boolean needsKey() {
        return keyPlacement != KeyPlacement.NONE;
    }

    /**
     * The URI to fetch the live feed from, with the key added when it goes in the query string. The result holds
     * the key, so it must never be logged: use {@link #liveUrl()} in messages instead.
     */
    public URI liveRequestUri(Optional<Secret> key) {
        if (needsKey() && key.isEmpty()) {
            throw new IllegalStateException("feed " + id + " needs a key and none is set");
        }
        if (keyPlacement != KeyPlacement.QUERY_PARAMETER) {
            return liveUrl;
        }
        String param = keyName + "=" + URLEncoder.encode(key.orElseThrow().reveal(), StandardCharsets.UTF_8);
        String query = liveUrl.getRawQuery() == null ? param : liveUrl.getRawQuery() + "&" + param;
        String base = liveUrl.toString();
        int cut = base.indexOf('?');
        int fragment = base.indexOf('#');
        String head = cut >= 0 ? base.substring(0, cut) : fragment >= 0 ? base.substring(0, fragment) : base;
        return URI.create(head + "?" + query);
    }

    /** A copy with another status. */
    public Feed withStatus(FeedStatus newStatus) {
        return new Feed(id, city, agency, staticGtfsUrl, liveUrl, keyPlacement, keyName, pollInterval, licenceNote,
                newStatus);
    }
}
