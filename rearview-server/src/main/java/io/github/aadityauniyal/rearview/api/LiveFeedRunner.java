package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.admin.FeedRunner;
import io.github.aadityauniyal.rearview.admin.FeedSettings;
import io.github.aadityauniyal.rearview.core.PingStore;
import io.github.aadityauniyal.rearview.core.ReliabilityStore;
import io.github.aadityauniyal.rearview.feed.Feed;
import io.github.aadityauniyal.rearview.feed.Secret;
import io.github.aadityauniyal.rearview.gtfs.GtfsReader;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfsLoader;
import io.github.aadityauniyal.rearview.health.HealthWindow;
import io.github.aadityauniyal.rearview.ingest.IngestResult;
import io.github.aadityauniyal.rearview.ingest.Ingester;
import io.github.aadityauniyal.rearview.ingest.LatestPositions;
import io.github.aadityauniyal.rearview.poll.FeedPoller;
import io.github.aadityauniyal.rearview.poll.FeedSource;
import io.github.aadityauniyal.rearview.poll.HttpFeedSource;
import io.github.aadityauniyal.rearview.poll.PollingService;
import io.github.aadityauniyal.rearview.poll.SnapshotListener;
import io.github.aadityauniyal.rearview.reliability.LiveReliability;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Runs the feeds admins add: loads each feed's static GTFS, then serves its city and polls its live positions into
 * the stores. A city is served only once its timetable has loaded, as every public view needs it. A timetable that
 * fails to load is tried again later; a loaded one is refreshed now and then, and a failed refresh keeps the
 * version in use.
 */
public final class LiveFeedRunner implements FeedRunner, AutoCloseable {

    /** How long to wait before trying again a timetable that did not load. */
    public static final Duration TIMETABLE_RETRY = Duration.ofMinutes(5);

    /** How often a loaded timetable is checked for a new version. */
    public static final Duration TIMETABLE_REFRESH = Duration.ofHours(6);

    /** How long each period of a feed's health report runs. */
    public static final Duration HEALTH_PERIOD = Duration.ofDays(1);

    /** How often each served feed finishes its due hours and recomputes late ones. */
    public static final Duration SUMMARIZE_EVERY = Duration.ofMinutes(1);

    /** Where a feed's data comes from, so tests can give their own. */
    public interface Sources {
        FeedSource live(Feed feed, Optional<Secret> key);

        StaticGtfsLoader.Fetcher timetable(Feed feed);
    }

    private final Cities cities;
    private final PingStore pings;
    private final ReliabilityStore reliability;
    private final Clock clock;
    private final Sources sources;
    private final Duration retry;
    private final Duration summarizeEvery;
    private final PollingService polling;
    private final ScheduledExecutorService loading;
    private final ScheduledExecutorService summarizing;
    private final Map<String, Running> running = new HashMap<>();

    public LiveFeedRunner(Cities cities, PingStore pings, ReliabilityStore reliability, Clock clock, Sources sources,
            int pollingThreads, Duration retry, Duration summarizeEvery) {
        this.cities = cities;
        this.pings = pings;
        this.reliability = reliability;
        this.clock = clock;
        this.sources = sources;
        this.retry = retry;
        this.summarizeEvery = summarizeEvery;
        this.polling = new PollingService(pollingThreads, clock);
        // One thread: timetables are large, so loading two at once would only double the memory needed.
        this.loading = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "timetable-loader");
            thread.setDaemon(true);
            return thread;
        });
        // One thread: feeds take turns, so a large city's hour does not slow polling.
        this.summarizing = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "hour-summarizer");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Fetches over HTTP: live positions with redirects refused, as they carry the key; timetables with none sent. */
    public static Sources http() {
        HttpClient live = HttpFeedSource.defaultClient(Duration.ofSeconds(10));
        HttpClient timetables = StaticGtfsLoader.defaultClient(Duration.ofSeconds(10));
        return new Sources() {
            @Override
            public FeedSource live(Feed feed, Optional<Secret> key) {
                return new HttpFeedSource(feed, key, live, Duration.ofSeconds(20), HttpFeedSource.DEFAULT_MAX_BYTES);
            }

            @Override
            public StaticGtfsLoader.Fetcher timetable(Feed feed) {
                return StaticGtfsLoader.http(feed.staticGtfsUrl(), timetables, Duration.ofMinutes(2),
                        StaticGtfsLoader.DEFAULT_MAX_BYTES);
            }
        };
    }

    /** One feed being run. Its fields change under the runner's lock. */
    private final class Running {
        final FeedSettings settings;
        final StaticGtfsLoader timetable;
        final LatestPositions live;
        final FeedPoller poller;
        final LiveReliability figures;
        final HealthWindow health;
        boolean stopped;
        boolean serving;
        String state = "loading timetable";
        String detail = "";
        String figuresNote = "";
        ScheduledFuture<?> next;
        ScheduledFuture<?> summarize;

        Running(FeedSettings settings, Optional<Secret> key) {
            this.settings = settings;
            this.timetable = new StaticGtfsLoader(sources.timetable(settings.feed()), new GtfsReader(), clock);
            this.live = new LatestPositions(settings.number());
            this.health = new HealthWindow(clock.instant(), HEALTH_PERIOD);
            PingStore watched = live.watching(pings);
            this.figures = new LiveReliability(settings.number(), pings, reliability,
                    () -> timetable.current().orElseThrow(), clock);
            Ingester ingester = new Ingester(watched, settings.number(), figures.lateHours());
            this.poller = new FeedPoller(settings.feed(), sources.live(settings.feed(), key), new SnapshotListener() {
                @Override
                public void onSnapshot(Feed feed, Instant fetchedAt, byte[] bytes) {
                    // Measured whether or not it can be stored: a feed's health is about what it sends.
                    health.add(fetchedAt, bytes);
                    try {
                        IngestResult result = ingester.ingest(fetchedAt, bytes);
                        figures.snapshotStored(fetchedAt);
                        report("polling", "last snapshot at " + fetchedAt + ": " + result.written()
                                + " positions stored, " + result.unchanged() + " unchanged");
                    } catch (IOException | RuntimeException e) {
                        report("failing", "the snapshot fetched at " + fetchedAt + " could not be stored: "
                                + e.getMessage());
                    }
                }

                @Override
                public void onFailure(Feed feed, Instant failedAt, Exception error) {
                    report("failing", error.getMessage());
                }
            }, clock);
        }

        private void report(String newState, String newDetail) {
            synchronized (LiveFeedRunner.this) {
                if (!stopped) {
                    state = newState;
                    detail = newDetail;
                }
            }
        }
    }

    @Override
    public synchronized void start(FeedSettings settings, Optional<Secret> key) {
        stop(settings.id());
        Running feed = new Running(settings, key);
        running.put(settings.id(), feed);
        feed.next = loading.schedule(() -> load(feed), 0, TimeUnit.MILLISECONDS);
    }

    private void load(Running feed) {
        // Outside the lock: a large timetable takes seconds to fetch and read.
        StaticGtfsLoader.Refresh refresh = feed.timetable.refresh();
        synchronized (this) {
            if (feed.stopped) {
                return;
            }
            if (feed.timetable.current().isEmpty()) {
                feed.state = "failing";
                feed.detail = "the timetable did not load, so the city is not served yet; trying again in "
                        + retry.toMinutes() + " min: " + refresh.message();
                feed.next = loading.schedule(() -> load(feed), retry.toMillis(), TimeUnit.MILLISECONDS);
                return;
            }
            if (!feed.serving) {
                FeedSettings settings = feed.settings;
                try {
                    cities.add(new City(settings.slug(), settings.feed().city(), settings.number(),
                            () -> feed.timetable.current().orElseThrow(), pings, reliability, feed.live,
                            new City.Credit(settings.feed().agency(), settings.feed().licenceNote())));
                } catch (IllegalArgumentException e) {
                    feed.state = "failing";
                    feed.detail = e.getMessage();
                    return;
                }
                try {
                    // Before the first poll, which would hide how long polling had stopped.
                    feed.figures.start();
                } catch (IOException e) {
                    cities.remove(settings.slug());
                    feed.state = "failing";
                    feed.detail = "could not read the feed's finished hours: " + e.getMessage();
                    return;
                }
                feed.serving = true;
                feed.state = "polling";
                feed.detail = "timetable loaded: " + refresh.message();
                polling.start(feed.poller);
                feed.summarize = summarizing.scheduleWithFixedDelay(() -> summarize(feed),
                        summarizeEvery.toMillis(), summarizeEvery.toMillis(), TimeUnit.MILLISECONDS);
            }
            feed.next = loading.schedule(() -> load(feed), TIMETABLE_REFRESH.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Finishes a feed's due hours, and notes how far its figures reach. */
    private void summarize(Running feed) {
        String note;
        try {
            feed.figures.run();
            note = feed.figures.watermark().isPresent()
                    ? "wait figures up to " + Instant.ofEpochMilli(feed.figures.watermark().getAsLong())
                    : "no hour finished yet";
        } catch (IOException | RuntimeException e) {
            note = "summarizing hours failed: " + e.getMessage();
        }
        synchronized (this) {
            feed.figuresNote = note;
        }
    }

    @Override
    public synchronized void stop(String feedId) {
        Running feed = running.remove(feedId);
        if (feed == null) {
            return;
        }
        feed.stopped = true;
        if (feed.next != null) {
            feed.next.cancel(false);
        }
        if (feed.summarize != null) {
            feed.summarize.cancel(false);
        }
        polling.stop(feed.poller);
        if (feed.serving) {
            cities.remove(feed.settings.slug());
        }
    }

    @Override
    public synchronized RunState state(String feedId) {
        Running feed = running.get(feedId);
        if (feed == null) {
            return new RunState("stopped", "");
        }
        return new RunState(feed.state, feed.figuresNote.isEmpty() ? feed.detail
                : feed.detail + "; " + feed.figuresNote);
    }

    @Override
    public List<HealthWindow.Period> health(String feedId) {
        Running feed;
        synchronized (this) {
            feed = running.get(feedId);
        }
        // Outside the lock: measuring takes a moment for a large city, and polling must not wait for it.
        return feed == null ? List.of() : feed.health.periods(clock.instant(), feed.timetable.current());
    }

    @Override
    public void close() {
        List<String> ids;
        synchronized (this) {
            ids = List.copyOf(running.keySet());
        }
        ids.forEach(this::stop);
        polling.close();
        loading.shutdownNow();
        summarizing.shutdownNow();
    }
}
