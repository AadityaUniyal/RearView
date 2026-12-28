package io.github.aadityauniyal.rearview.poll;

import io.github.aadityauniyal.rearview.feed.FeedStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the pollers of every active feed. Each poller schedules its own next poll, so feeds keep their own
 * intervals. Fetches time out, and the threads are shared, so a slow feed can delay others by at most its timeout
 * while every thread is busy; give the service as many threads as feeds that may be slow at once.
 */
public final class PollingService implements AutoCloseable {

    private final ScheduledExecutorService executor;
    private final Clock clock;
    private final List<FeedPoller> pollers = new ArrayList<>();

    public PollingService(int threads, Clock clock) {
        AtomicInteger count = new AtomicInteger();
        this.executor = Executors.newScheduledThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "feed-poller-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.clock = clock;
    }

    /** Starts polling a feed at once, unless it is paused. */
    public synchronized void start(FeedPoller poller) {
        if (poller.feed().status() != FeedStatus.ACTIVE) {
            return;
        }
        pollers.add(poller);
        executor.execute(() -> run(poller));
    }

    /** Stops polling a feed. A poll already under way finishes, and no other starts. */
    public synchronized void stop(FeedPoller poller) {
        pollers.remove(poller);
    }

    private synchronized boolean polling(FeedPoller poller) {
        return pollers.contains(poller);
    }

    private void run(FeedPoller poller) {
        if (executor.isShutdown() || !polling(poller)) {
            return;
        }
        Instant next = poller.poll();
        if (!polling(poller)) {
            return;
        }
        long waitMillis = Math.max(0, Duration.between(clock.instant(), next).toMillis());
        try {
            executor.schedule(() -> run(poller), waitMillis, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // Shutting down.
        }
    }

    public synchronized List<FeedPoller> pollers() {
        return List.copyOf(pollers);
    }

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
