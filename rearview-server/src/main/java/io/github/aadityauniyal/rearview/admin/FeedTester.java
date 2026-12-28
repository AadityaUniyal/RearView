package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedFormatException;
import io.github.aadityauniyal.rearview.feed.FeedParser;
import io.github.aadityauniyal.rearview.feed.FeedSnapshot;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.rearview.feed.VehiclePing;
import io.github.aadityauniyal.rearview.poll.HttpFeedSource;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Fetches a feed's live vehicle positions once and says whether RearView could use them, so an admin can check a
 * URL and key before saving a feed. The fetch goes to the URL the admin gave, from the server, with redirects
 * refused; the report never holds the key.
 */
public final class FeedTester {

    /** A snapshot older than this is reported, as the feed may have stopped updating. */
    public static final Duration STALE = Duration.ofMinutes(5);

    /** One fetch. */
    public interface Fetch {
        byte[] fetch(Feed feed, Optional<Secret> key) throws IOException;
    }

    /**
     * What the test found.
     *
     * @param ok         whether the feed answered with vehicle positions RearView can store
     * @param message    one line for the admin: what worked, or what to fix
     * @param warnings   things that work but deserve a look
     * @param bytes      size of the response
     * @param vehicles   usable vehicle positions
     * @param withTrip   of those, how many name a trip, which arrival detection relies on
     * @param ageSeconds how old the snapshot was, by its own header, if it gave a time
     */
    public record Report(boolean ok, String message, List<String> warnings, int bytes, int vehicles, int withTrip,
            Optional<Long> ageSeconds) {

        public Report {
            warnings = List.copyOf(warnings);
        }

        static Report failed(String message) {
            return new Report(false, message, List.of(), 0, 0, 0, Optional.empty());
        }
    }

    private final Fetch fetch;
    private final Clock clock;

    public FeedTester(Fetch fetch, Clock clock) {
        this.fetch = fetch;
        this.clock = clock;
    }

    /** A tester that fetches over HTTP, as the poller does. */
    public static FeedTester http(Clock clock) {
        HttpClient client = HttpFeedSource.defaultClient(Duration.ofSeconds(10));
        return new FeedTester((feed, key) -> new HttpFeedSource(feed, key, client, Duration.ofSeconds(20),
                HttpFeedSource.DEFAULT_MAX_BYTES).fetch(), clock);
    }

    public Report test(Feed feed, Optional<Secret> key) {
        if (feed.needsKey() && key.isEmpty()) {
            return Report.failed("this feed needs a key to test it");
        }
        byte[] bytes;
        try {
            bytes = fetch.fetch(feed, key);
        } catch (IOException | RuntimeException e) {
            // HttpFeedSource words its errors without the key.
            return Report.failed(String.valueOf(e.getMessage()));
        }
        FeedSnapshot snapshot;
        try {
            snapshot = FeedParser.parse(bytes);
        } catch (FeedFormatException e) {
            return new Report(false, "the response is not GTFS-Realtime: " + e.getMessage(), List.of(),
                    bytes.length, 0, 0, Optional.empty());
        }
        List<String> warnings = new ArrayList<>();
        Optional<Long> age = Optional.empty();
        if (snapshot.headerTimestampSeconds() > 0) {
            long seconds = clock.instant().getEpochSecond() - snapshot.headerTimestampSeconds();
            age = Optional.of(seconds);
            if (seconds > STALE.toSeconds()) {
                warnings.add("the snapshot is " + seconds / 60 + " minutes old; the feed may have stopped updating");
            } else if (seconds < -60) {
                warnings.add("the snapshot's time is " + -seconds + " s ahead of this server's clock");
            }
        } else {
            warnings.add("the snapshot gives no time, so each position's own time is used");
        }
        if (snapshot.differential()) {
            warnings.add("the feed sends only changes; RearView expects whole snapshots");
        }
        int skipped = snapshot.withoutPosition() + snapshot.badPosition() + snapshot.withoutVehicleId();
        if (skipped > 0) {
            warnings.add(skipped + " vehicle(s) were left out: " + snapshot.withoutPosition() + " without a position, "
                    + snapshot.badPosition() + " with a bad one, " + snapshot.withoutVehicleId() + " without an id");
        }
        int vehicles = snapshot.pings().size();
        int withTrip = (int) snapshot.pings().stream().map(VehiclePing::tripId).filter(t -> !t.isEmpty()).count();
        if (vehicles > 0 && withTrip < vehicles) {
            warnings.add((vehicles - withTrip) + " of " + vehicles + " vehicles name no trip; they are matched to "
                    + "the timetable by the stops they pass");
        }
        if (vehicles == 0) {
            return new Report(false, "the feed answered, but with no vehicle positions", warnings, bytes.length, 0, 0,
                    age);
        }
        return new Report(true, vehicles + " vehicles reported", warnings, bytes.length, vehicles, withTrip, age);
    }
}
