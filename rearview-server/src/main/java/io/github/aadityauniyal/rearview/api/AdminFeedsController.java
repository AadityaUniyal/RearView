package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.admin.FeedRegistry;
import io.github.aadityauniyal.rearview.admin.FeedRunner;
import io.github.aadityauniyal.rearview.admin.FeedSettings;
import io.github.aadityauniyal.rearview.admin.FeedTester;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.FeedStatus;
import io.github.aadityauniyal.rearview.feed.KeyPlacement;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.rearview.health.FeedHealth;
import io.github.aadityauniyal.rearview.health.HealthWindow;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Adding, editing, testing, pausing and removing feeds. Every endpoint here needs a signed-in admin
 * ({@link AdminGuard}). A feed's key is accepted, but never sent back: a feed shows only whether it has one.
 */
@RestController
public class AdminFeedsController {

    /** The longest key accepted. Keys seen so far are under a hundred characters. */
    public static final int MAX_KEY = 4096;

    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    /**
     * A feed as an admin sends it. {@code keyPlacement} is {@code NONE}, {@code QUERY_PARAMETER} or {@code HEADER}
     * and defaults to {@code NONE}. {@code key} is left out on an edit to keep the stored key. {@code licenceNote}
     * is needed: a city is served only under its publisher's licence, with the credit it asks for.
     */
    public record FeedRequest(String id, String slug, String city, String agency, String staticGtfsUrl,
            String liveUrl, String keyPlacement, String keyName, Long pollIntervalSeconds, String licenceNote,
            String key) {

        /** Hides the key, should a request ever be printed. */
        @Override
        public String toString() {
            return "FeedRequest[id=" + id + ", key=" + (key == null ? "none" : "[redacted]") + "]";
        }
    }

    /** A feed as the API shows it: everything but the key. */
    public record FeedView(String id, int number, String slug, String city, String agency, String staticGtfsUrl,
            String liveUrl, String keyPlacement, String keyName, boolean hasKey, long pollIntervalSeconds,
            String licenceNote, String status, String state, String stateDetail, String addedAt, String changedAt) {
    }

    public record FeedList(List<FeedView> feeds) {
    }

    /** @param periods the day under way, then the whole day before it; none while the feed is not polled */
    public record HealthView(String id, String state, String stateDetail, List<PeriodView> periods) {
    }

    /** @param complete false for the period still under way, whose {@code to} is now */
    public record PeriodView(String from, String to, boolean complete, FeedHealth health) {
    }

    public record TestView(boolean ok, String message, List<String> warnings, int bytes, int vehicles, int withTrip,
            Long ageSeconds) {
    }

    private final FeedRegistry registry;
    private final FeedTester tester;

    public AdminFeedsController(FeedRegistry registry, FeedTester tester) {
        this.registry = registry;
        this.tester = tester;
    }

    @GetMapping("/api/admin/feeds")
    public FeedList list() {
        List<FeedView> views = new ArrayList<>();
        for (FeedSettings settings : registry.all()) {
            views.add(view(settings));
        }
        return new FeedList(views);
    }

    @GetMapping("/api/admin/feeds/{id}")
    public FeedView get(@PathVariable("id") String id) {
        return view(existing(id));
    }

    @PostMapping("/api/admin/feeds")
    public ResponseEntity<FeedView> add(@RequestBody(required = false) FeedRequest request) {
        Draft draft = draft(request);
        FeedSettings added = call(() -> registry.add(draft.feed(), draft.slug(), draft.key()));
        return ResponseEntity.created(URI.create("/api/admin/feeds/" + added.id())).body(view(added));
    }

    @PutMapping("/api/admin/feeds/{id}")
    public FeedView edit(@PathVariable("id") String id, @RequestBody(required = false) FeedRequest request) {
        existing(id);
        Draft draft = draft(request);
        return view(call(() -> registry.edit(id, draft.feed(), draft.slug(), draft.key())));
    }

    @PostMapping("/api/admin/feeds/{id}/pause")
    public FeedView pause(@PathVariable("id") String id) {
        existing(id);
        return view(call(() -> registry.pause(id)));
    }

    @PostMapping("/api/admin/feeds/{id}/resume")
    public FeedView resume(@PathVariable("id") String id) {
        existing(id);
        return view(call(() -> registry.resume(id)));
    }

    @DeleteMapping("/api/admin/feeds/{id}")
    public ResponseEntity<Void> remove(@PathVariable("id") String id) {
        existing(id);
        call(() -> {
            registry.remove(id);
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    /** How usable the feed's snapshots have been, from what this server has polled of it. */
    @GetMapping("/api/admin/feeds/{id}/health")
    public HealthView health(@PathVariable("id") String id) {
        existing(id);
        FeedRunner.RunState state = call(() -> registry.state(id));
        List<PeriodView> periods = new ArrayList<>();
        for (HealthWindow.Period period : call(() -> registry.health(id))) {
            periods.add(new PeriodView(period.from().toString(), period.to().toString(), period.complete(),
                    period.health()));
        }
        return new HealthView(id, state.state(), state.detail(), periods);
    }

    /** Tests a feed before it is saved; the key, if it needs one, comes in the request. */
    @PostMapping("/api/admin/feeds/test")
    public TestView testDraft(@RequestBody(required = false) FeedRequest request) {
        Draft draft = draft(request);
        return view(tester.test(draft.feed(), draft.key()));
    }

    /** Tests a saved feed with its stored key. */
    @PostMapping("/api/admin/feeds/{id}/test")
    public TestView testSaved(@PathVariable("id") String id) {
        FeedSettings settings = existing(id);
        return view(tester.test(settings.feed(), call(() -> registry.key(id))));
    }

    private FeedSettings existing(String id) {
        return registry.find(id).orElseThrow(() -> new NotFoundException("no feed has the id " + id));
    }

    private FeedView view(FeedSettings settings) {
        Feed feed = settings.feed();
        FeedRunner.RunState state = call(() -> registry.state(settings.id()));
        boolean hasKey = call(() -> registry.hasKey(settings.id()));
        return new FeedView(feed.id(), settings.number(), settings.slug(), feed.city(), feed.agency(),
                feed.staticGtfsUrl().toString(), feed.liveUrl().toString(), feed.keyPlacement().name(),
                feed.keyName(), hasKey, feed.pollInterval().toSeconds(), feed.licenceNote(), feed.status().name(),
                state.state(), state.detail(), settings.addedAt().toString(), settings.changedAt().toString());
    }

    private static TestView view(FeedTester.Report report) {
        return new TestView(report.ok(), report.message(), report.warnings(), report.bytes(), report.vehicles(),
                report.withTrip(), report.ageSeconds().orElse(null));
    }

    private record Draft(Feed feed, String slug, Optional<Secret> key) {
    }

    /** Checks a request in full, so a refused one says what to fix and changes nothing. */
    private static Draft draft(FeedRequest request) {
        if (request == null) {
            throw new BadRequestException("send the feed as a JSON object");
        }
        String id = required("id", request.id());
        String slug = required("slug", request.slug());
        if (!FeedSettings.isSlug(slug)) {
            throw new BadRequestException("slug is lower-case letters, digits and single hyphens, at most 40 "
                    + "characters");
        }
        if (request.pollIntervalSeconds() == null) {
            throw new BadRequestException("pollIntervalSeconds is needed");
        }
        KeyPlacement placement = placement(request.keyPlacement());
        Optional<Secret> key = Optional.empty();
        if (request.key() != null) {
            String text = request.key();
            if (text.isEmpty() || text.length() > MAX_KEY || CONTROL.matcher(text).find() || text.isBlank()
                    || !text.strip().equals(text)) {
                throw new BadRequestException("the key must be 1 to " + MAX_KEY + " characters, with no spaces at "
                        + "either end and no control characters");
            }
            key = Optional.of(Secret.of(text));
        }
        try {
            Feed feed = new Feed(id, required("city", request.city()).strip(),
                    required("agency", request.agency()).strip(), url("staticGtfsUrl", request.staticGtfsUrl()),
                    url("liveUrl", request.liveUrl()), placement,
                    request.keyName() == null ? "" : request.keyName(),
                    Duration.ofSeconds(request.pollIntervalSeconds()),
                    required("licenceNote", request.licenceNote()).strip(), FeedStatus.ACTIVE);
            // Checks the limits on names, URLs and the poll interval; the number is set when the feed is added.
            new FeedSettings(feed, FeedRegistry.FIRST_NUMBER, slug, java.time.Instant.EPOCH, java.time.Instant.EPOCH);
            return new Draft(feed, slug, key);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
    }

    private static String required(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(name + " is needed");
        }
        return value;
    }

    private static URI url(String name, String value) {
        String text = required(name, value).strip();
        try {
            return new URI(text);
        } catch (URISyntaxException e) {
            throw new BadRequestException(name + " is not a valid URL");
        }
    }

    private static KeyPlacement placement(String value) {
        if (value == null || value.isBlank()) {
            return KeyPlacement.NONE;
        }
        try {
            return KeyPlacement.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("keyPlacement must be NONE, QUERY_PARAMETER or HEADER");
        }
    }

    private interface Call<T> {
        T run() throws IOException;
    }

    /** Runs a registry call, turning its refusals into the API's answers. */
    private static <T> T call(Call<T> call) {
        try {
            return call.run();
        } catch (FeedRegistry.NoSuchFeedException e) {
            throw new NotFoundException(e.getMessage());
        } catch (FeedRegistry.ConflictException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
